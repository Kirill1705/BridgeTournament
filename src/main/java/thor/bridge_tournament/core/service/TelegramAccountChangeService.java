package thor.bridge_tournament.core.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.core.port.output.TransactionalManager;
import thor.bridge_tournament.core.port.output.repository.TelegramAccountChangeRepository;
import thor.bridge_tournament.core.port.output.repository.TelegramAccountChangeRepository.Change;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
public class TelegramAccountChangeService {
    private static final Pattern USERNAME = Pattern.compile("[a-z0-9_]{1,32}");
    private static final Duration REQUEST_LIFETIME = Duration.ofHours(1);
    private final TelegramAccountChangeRepository requests;
    private final UserIdentityService identities;
    private final TransactionalManager transactions;

    public Change request(UUID actor, long telegramId, String input) {
        String username = normalizeUsername(input);
        if (username == null) throw new DomainValidationException("Введите @username нового аккаунта Telegram.");
        return transactions.executeTransactional(() -> {
            UserDto profile = identities.getProfile(actor, identity(telegramId));
            if (identities.findLinkedAccount(IdentityProvider.TELEGRAM, username).filter(identity(telegramId)::equals).isPresent()) {
                throw new DomainValidationException("Укажите другой Telegram-аккаунт.");
            }
            String sourceLabel = profile.username() == null ? profile.name() + " " + profile.surname() : "@" + profile.username();
            Change change = new Change(UUID.randomUUID(), actor, telegramId, sourceLabel, username, null, Instant.now().plus(REQUEST_LIFETIME));
            requests.save(change);
            return change;
        });
    }

    public void rememberContact(long telegramId, String username) {
        transactions.executeTransactional(() -> requests.rememberContact(telegramId, normalizeUsername(username)));
    }

    public Optional<Long> findContact(String username) {
        return requests.findContact(username);
    }

    public Optional<Long> findKnownChat(String username) {
        return findContact(username).or(() -> identities.findLinkedAccount(IdentityProvider.TELEGRAM, username)
                .flatMap(account -> {
                    try {
                        long telegramId = Long.parseLong(account.externalId());
                        return telegramId > 0 ? Optional.of(telegramId) : Optional.empty();
                    } catch (NumberFormatException ignored) {
                        return Optional.empty();
                    }
                }));
    }

    public List<Change> findWaiting(String username) {
        String normalized = normalizeUsername(username);
        return normalized == null ? List.of() : requests.findWaiting(normalized);
    }

    public boolean claimNotification(Change change, long telegramId) {
        return telegramId != change.previousTelegramId()
                && requests.claimNotification(change.id(), telegramId);
    }

    public void releaseNotification(UUID requestId, long telegramId) {
        requests.releaseNotification(requestId, telegramId);
    }

    public Decision decide(UUID requestId, long telegramId, String username, boolean confirmed) {
        return transactions.executeTransactional(() -> {
            Change change = requests.findForUpdate(requestId)
                    .filter(request -> Long.valueOf(telegramId).equals(request.notifiedTelegramId()))
                    .filter(request -> request.targetUsername().equals(normalizeUsername(username)))
                    .orElseThrow(() -> new DomainValidationException("Запрос на смену Telegram недоступен или истёк."));
            Optional<UUID> mergedProfile = confirmed
                    ? identities.transferTelegramAccount(change.userId(), change.previousTelegramId(), telegramId, change.targetUsername())
                    : Optional.empty();
            requests.delete(requestId);
            return new Decision(change, mergedProfile);
        });
    }

    public static String normalizeUsername(String username) {
        if (username == null) return null;
        String value = username.strip().replaceFirst("^@", "").toLowerCase(Locale.ROOT);
        return USERNAME.matcher(value).matches() ? value : null;
    }

    private ExternalIdentity identity(long telegramId) {
        return new ExternalIdentity(IdentityProvider.TELEGRAM, Long.toString(telegramId));
    }

    public record Decision(Change change, Optional<UUID> mergedProfile) {
    }
}
