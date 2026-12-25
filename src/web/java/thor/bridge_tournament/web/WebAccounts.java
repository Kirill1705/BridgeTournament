package thor.bridge_tournament.web;

import jakarta.persistence.EntityManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.core.port.input.UserService;
import thor.bridge_tournament.presentation.telegram.TelegramAccountTransferred;
import thor.bridge_tournament.web.LoginRequests.Channel;
import thor.bridge_tournament.web.LoginRequests.Link;
import thor.bridge_tournament.web.LoginRequests.Proof;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

@Service
public class WebAccounts {
    public static final Duration SESSION_LIFETIME = Duration.ofDays(400);
    private static final Logger LOG = LoggerFactory.getLogger(WebAccounts.class);
    private static final String BY_NAME = "NOT u.removed AND lower(u.surname) = lower(?) AND lower(u.name) = lower(?)";
    private static final String METHODS = """
            EXISTS (SELECT 1 FROM web_password_accounts p WHERE p.user_id = u.id) AS has_password,
            EXISTS (SELECT 1 FROM external_accounts e WHERE e.user_id = u.id AND e.provider = 'TELEGRAM'
                    AND e.external_id ~ '^[1-9][0-9]*$') AS has_telegram
            """;
    // Historical player entries can share a name without having any sign-in credentials.
    private static final String SIGN_IN_PROFILES = """
            SELECT id, has_password, has_telegram
            FROM (SELECT u.id, %s FROM users u WHERE %s) AS named_players
            WHERE (has_password OR has_telegram)
            """.formatted(METHODS, BY_NAME);
    private final JdbcTemplate jdbc;
    private final EntityManager entities;
    private final UserIdentityService identities;
    private final UserService users;
    private final PasswordEncoder passwords;
    private final String dummyHash;
    private final TransactionTemplate transactions;

    public WebAccounts(JdbcTemplate jdbc, EntityManager entities, UserIdentityService identities,
                       UserService users, PasswordEncoder passwords, TransactionTemplate transactions) {
        this.transactions = transactions;
        this.jdbc = jdbc;
        this.entities = entities;
        this.identities = identities;
        this.users = users;
        this.passwords = passwords;
        this.dummyHash = passwords.encode(WebSecrets.token());
    }

    public Methods methods(String surname, String name) {
        List<Methods> rows = jdbc.query(SIGN_IN_PROFILES + " LIMIT 2",
                (row, index) -> methods(row), surname.strip(), name.strip());
        if (rows.size() > 1) LOG.debug("web_login_methods_unavailable reason=ambiguous_name");
        return rows.size() == 1 ? rows.getFirst() : new Methods(false, false);
    }

    private static Methods methods(ResultSet row) throws SQLException {
        return new Methods(row.getBoolean("has_password"), row.getBoolean("has_telegram"));
    }

    @Transactional
    public Link prepareLink(String device, Channel target, String password) {
        Profile profile = requireSession(device);
        requireMissing(profile, target);
        LOG.info("web_link_requested actor_id={} target={}", profile.id(), target);
        if (target == Channel.PASSWORD) {
            Long telegramId = jdbc.queryForObject("SELECT telegram_id FROM web_sessions WHERE token_hash = ?",
                    Long.class, WebSecrets.hash(device));
            if (telegramId == null) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Войдите через Telegram.");
            return new Link(profile.id(), WebSecrets.hash(device), telegramId, passwords.encode(password));
        }
        String hash = jdbc.queryForObject("SELECT password_hash FROM web_password_accounts WHERE user_id = ?",
                String.class, profile.id());
        if (!passwords.matches(password, hash)) {
            LOG.info("web_link_rejected actor_id={} reason=wrong_password", profile.id());
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Неверный пароль.");
        }
        return new Link(profile.id(), WebSecrets.hash(device), null, null);
    }

    @Transactional
    public void finishLink(Proof proof, String device) {
        Link link = proof.link();
        Profile profile = requireSession(device);
        if (!profile.id().equals(link.userId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Сеанс изменился. Начните привязку заново.");
        }
        var identity = new ExternalIdentity(IdentityProvider.TELEGRAM, Long.toString(proof.telegramId()));
        if (link.expectedTelegramId() != null) {
            requireMissing(profile, Channel.PASSWORD);
            if (link.expectedTelegramId() != proof.telegramId()
                    || identities.findLinkedAccount(profile.id(), IdentityProvider.TELEGRAM).filter(identity::equals).isEmpty()) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Подтвердите действие в своём аккаунте Telegram.");
            }
            requireUniqueLogin(profile);
            int inserted = jdbc.update("""
                    INSERT INTO web_password_accounts(user_id, password_hash) VALUES (?, ?) ON CONFLICT DO NOTHING
                    """, profile.id(), link.passwordHash());
            if (inserted == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "Пароль уже установлен.");
        } else {
            requireMissing(profile, Channel.TELEGRAM);
            identities.linkVerifiedAccount(profile.id(), identity, proof.username());
        }
        LOG.info("web_link_completed request_id={} actor_id={} telegram_id={} target={}", proof.id(), profile.id(),
                proof.telegramId(), link.expectedTelegramId() == null ? Channel.TELEGRAM : Channel.PASSWORD);
    }

    private Profile requireSession(String device) {
        Profile profile = resume(device);
        if (profile == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Войдите в аккаунт заново.");
        return profile;
    }

    private void requireMissing(Profile profile, Channel target) {
        if (target == Channel.PASSWORD && (profile.channel() != Channel.TELEGRAM || profile.methods().password())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Пароль уже установлен.");
        }
        if (target == Channel.TELEGRAM && (profile.channel() != Channel.PASSWORD || profile.methods().telegram())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Telegram уже привязан.");
        }
    }

    private void requireUniqueLogin(Profile profile) {
        lockName(profile.surname(), profile.name());
        if (Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (" + SIGN_IN_PROFILES + " AND id <> ?)",
                Boolean.class, profile.surname(), profile.name(), profile.id()))) {
            LOG.info("web_link_rejected actor_id={} reason=ambiguous_name", profile.id());
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Есть другой игрок с такой фамилией и именем. Уточните данные профиля перед установкой пароля.");
        }
    }

    public String register(UUID requestId, UserDto profile, String password, String previous) {
        String hash = passwords.encode(password);
        return transactions.execute(status -> {
            requireAvailableName(requestId, profile);
            UUID id = users.register(profile);
            entities.flush();
            jdbc.update("INSERT INTO web_password_accounts(user_id, password_hash) VALUES (?, ?)", id, hash);
            return createSession(requestId, id, null, previous, true);
        });
    }

    private List<Credential> credentials(String surname, String name) {
        return jdbc.query("SELECT u.id, p.password_hash FROM users u "
                        + "JOIN web_password_accounts p ON p.user_id = u.id WHERE " + BY_NAME,
                (row, index) -> new Credential(row.getObject(1, UUID.class), row.getString(2)), surname, name);
    }

    public String login(UUID requestId, String surname, String name, String password, String previous) {
        List<Credential> matches = credentials(surname, name);
        Credential account = matches.size() == 1 ? matches.getFirst() : null;
        // Run PBKDF2 without holding a database connection, including for unknown names.
        if (!passwords.matches(password, account == null ? dummyHash : account.hash()) || account == null) {
            LOG.info("web_password_rejected request_id={} ambiguous={}", requestId, matches.size() > 1);
            throw wrongCredentials();
        }
        return transactions.execute(status -> {
            if (!matches.equals(credentials(surname, name))) {
                LOG.info("web_password_rejected request_id={} reason=credentials_changed", requestId);
                throw wrongCredentials();
            }
            return createSession(requestId, account.id(), null, previous, false);
        });
    }

    private static ResponseStatusException wrongCredentials() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Неверная фамилия, имя или пароль.");
    }

    @Transactional
    public String telegram(Proof proof, UserDto registration, String previous) {
        var identity = new ExternalIdentity(IdentityProvider.TELEGRAM, Long.toString(proof.telegramId()));
        UUID userId = identities.resolve(identity, proof.username()).orElse(null);
        boolean isNew = userId == null;
        if (isNew) {
            if (registration == null) return null;
            requireAvailableName(proof.id(), registration);
            userId = identities.register(identity, new UserDto(null, proof.username(), registration.name(),
                    registration.surname(), registration.sportCategory()));
        }
        entities.flush();
        return createSession(proof.id(), userId, proof.telegramId(), previous, isNew);
    }

    private void lockName(String surname, String name) {
        // Serialize both website registration methods, even when there is no user row to lock yet.
        jdbc.queryForObject("SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(lower(?) || ' ' || lower(?), 0))",
                Integer.class, surname, name);
    }

    private void requireAvailableName(UUID requestId, UserDto profile) {
        lockName(profile.surname(), profile.name());
        boolean taken = Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM users u WHERE " + BY_NAME + ")",
                Boolean.class, profile.surname(), profile.name()));
        if (taken) {
            LOG.info("web_registration_rejected request_id={} reason=name_taken", requestId);
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Пользователь с такой фамилией и именем уже зарегистрирован.");
        }
    }

    private String createSession(UUID requestId, UUID userId, Long telegramId, String previous, boolean registration) {
        logout(previous);
        String secret = WebSecrets.token();
        jdbc.update("INSERT INTO web_sessions(token_hash, user_id, telegram_id) VALUES (?, ?, ?)",
                WebSecrets.hash(secret), userId, telegramId);
        LOG.info("web_signed_in request_id={} actor_id={} channel={} registration={}",
                requestId, userId, telegramId == null ? Channel.PASSWORD : Channel.TELEGRAM, registration);
        return secret;
    }

    private static final String VALID_SESSION = """
                WHERE s.user_id = u.id AND s.token_hash = ? AND NOT u.removed
                  AND s.last_seen_at > now() - ? * interval '1 second'
                  AND ((s.telegram_id IS NULL AND EXISTS (
                      SELECT 1 FROM web_password_accounts p WHERE p.user_id = u.id))
                    OR EXISTS (
                      SELECT 1 FROM external_accounts ea WHERE ea.user_id = u.id AND ea.provider = 'TELEGRAM'
                      AND ea.external_id = s.telegram_id::text))
                """;

    public UUID authenticatedUser(String token) {
        if (token == null) return null;
        return jdbc.queryForList("SELECT u.id FROM web_sessions s, users u " + VALID_SESSION,
                UUID.class, WebSecrets.hash(token), SESSION_LIFETIME.toSeconds()).stream().findFirst().orElse(null);
    }

    public boolean canWatch(byte[] sessionHash, UUID actor, UUID tournamentId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM web_sessions s, users u
                """ + VALID_SESSION + """
                    AND u.id = ?
                    AND (?::uuid IS NULL OR EXISTS (
                        SELECT 1 FROM tournament_tds td JOIN tournaments t ON t.id = td.tournament_id
                        WHERE td.td_id = u.id AND t.id = ? AND NOT t.removed)))
                """, Boolean.class, sessionHash, SESSION_LIFETIME.toSeconds(), actor, tournamentId, tournamentId));
    }

    public Profile resume(String token) {
        if (token == null) return null;
        return jdbc.query("UPDATE web_sessions s SET last_seen_at = now() FROM users u " + VALID_SESSION + """
                RETURNING u.id, u.name, u.surname, u.sport_category::float8 AS sport_category, s.telegram_id,
                """ + METHODS, (row, index) -> new Profile(row.getObject("id", UUID.class), row.getString("name"),
                        row.getString("surname"), row.getObject("sport_category", Double.class),
                        row.getObject("telegram_id") == null ? Channel.PASSWORD : Channel.TELEGRAM, methods(row)),
                WebSecrets.hash(token), SESSION_LIFETIME.toSeconds()).stream().findFirst().orElse(null);
    }

    @Scheduled(fixedDelayString = "PT24H")
    public void deleteExpiredSessions() {
        int removed = jdbc.update("DELETE FROM web_sessions WHERE last_seen_at <= now() - ? * interval '1 second'",
                SESSION_LIFETIME.toSeconds());
        LOG.info("web_sessions_expired count={}", removed);
    }

    public void logout(String token) {
        if (token == null) return;
        jdbc.query("DELETE FROM web_sessions WHERE token_hash = ? RETURNING user_id",
                (row, index) -> row.getObject(1, UUID.class), WebSecrets.hash(token))
                .forEach(id -> LOG.info("web_signed_out actor_id={}", id));
    }

    public void logoutEverywhere(String token) {
        Profile profile = resume(token);
        if (profile == null) return;
        int removed = jdbc.update("DELETE FROM web_sessions WHERE user_id = ?", profile.id());
        LOG.info("web_sessions_revoked actor_id={} count={}", profile.id(), removed);
    }

    @EventListener
    public void invalidate(TelegramAccountTransferred transfer) {
        int removed = jdbc.update("DELETE FROM web_sessions WHERE telegram_id IN (?, ?)",
                transfer.previousTelegramId(), transfer.newTelegramId());
        LOG.info("web_sessions_revoked reason=telegram_transfer count={}", removed);
    }

    private record Credential(UUID id, String hash) {}

    public record Methods(boolean password, boolean telegram) {}

    public record Profile(UUID id, String name, String surname, Double sportCategory, Channel channel, Methods methods) {}
}
