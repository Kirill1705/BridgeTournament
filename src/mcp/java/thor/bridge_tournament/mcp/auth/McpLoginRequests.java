package thor.bridge_tournament.mcp.auth;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import thor.bridge_tournament.mcp.McpApplication;
import thor.bridge_tournament.mcp.McpProperties;
import thor.bridge_tournament.presentation.telegram.TelegramAccountTransferred;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

@Component
@Profile(McpApplication.PROFILE)
public class McpLoginRequests {
    public static final int POLL_INTERVAL_SECONDS = 5;
    private static final int CAPACITY = 256;
    private static final Duration NOTIFICATION_INTERVAL = Duration.ofMinutes(1);
    private final Map<UUID, Login> requests = new HashMap<>();
    private final Map<String, Instant> recentRequests = new HashMap<>();
    private final SecureRandom random = new SecureRandom();
    private final Clock clock;
    private final Duration lifetime;

    @Autowired
    public McpLoginRequests(McpProperties properties) {
        this(Clock.systemUTC(), properties.loginTimeout());
    }

    public McpLoginRequests(Clock clock, Duration lifetime) {
        this.clock = clock;
        this.lifetime = lifetime;
    }

    public synchronized Optional<Challenge> start(String username, String scope) {
        Instant now = clock.instant();
        requests.values().removeIf(login -> !login.expiresAt.isAfter(now));
        recentRequests.values().removeIf(until -> !until.isAfter(now));
        if (requests.size() >= CAPACITY || recentRequests.containsKey(username)) return Optional.empty();

        UUID id = UUID.randomUUID();
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String deviceCode = id + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        String userCode = String.format(Locale.ROOT, "%06d", random.nextInt(1_000_000));
        Challenge challenge = new Challenge(id, deviceCode, userCode, lifetime.toSeconds());
        requests.put(id, new Login(deviceCode, username, scope, now.plus(lifetime), now));
        recentRequests.put(username, now.plus(NOTIFICATION_INTERVAL));
        return Optional.of(challenge);
    }

    public synchronized boolean bindRecipient(UUID id, long telegramId, UUID userId) {
        Login login = get(id);
        if (login == null || login.grant != null) return false;
        login.grant = new Grant(telegramId, userId, login.username, login.scope);
        return true;
    }

    public synchronized void clearUnsent(UUID id) {
        Login login = get(id);
        if (login != null && login.approved == null) login.grant = null;
    }

    public synchronized boolean decide(UUID id, long telegramId, boolean approve) {
        Login login = get(id);
        if (login == null || login.grant == null || login.grant.telegramId() != telegramId || login.approved != null) return false;
        login.approved = approve;
        return true;
    }

    public synchronized Exchange exchange(String deviceCode, Function<Grant, Optional<String>> issueToken) {
        UUID id = requestId(deviceCode);
        Login login = id == null ? null : get(id);
        if (login == null || !MessageDigest.isEqual(login.deviceCode, deviceCode.getBytes(StandardCharsets.US_ASCII))) {
            return Exchange.error("expired_token");
        }
        if (login.approved == null) {
            Instant now = clock.instant();
            if (now.isBefore(login.nextPollAt)) return Exchange.error("slow_down");
            login.nextPollAt = now.plusSeconds(POLL_INTERVAL_SECONDS);
            return Exchange.error("authorization_pending");
        }
        Optional<String> token = login.approved ? issueToken.apply(login.grant) : Optional.empty();
        requests.remove(id);
        return token.map(value -> new Exchange(value, login.scope, null)).orElseGet(() -> Exchange.error("access_denied"));
    }

    @EventListener
    public synchronized void invalidateLoginsAfterAccountChange(TelegramAccountTransferred change) {
        requests.values().removeIf(login -> login.grant != null && (login.grant.telegramId() == change.previousTelegramId()
                || login.grant.telegramId() == change.newTelegramId()));
    }

    private Login get(UUID id) {
        Login login = requests.get(id);
        if (login != null && !login.expiresAt.isAfter(clock.instant())) {
            requests.remove(id);
            return null;
        }
        return login;
    }

    private static UUID requestId(String code) {
        if (code == null || code.length() != 80 || code.charAt(36) != '.') return null;
        try {
            return UUID.fromString(code.substring(0, 36));
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    public record Challenge(UUID id, String deviceCode, String userCode, long expiresIn) {}

    public record Grant(long telegramId, UUID userId, String username, String scope) {}

    public record Exchange(String accessToken, String scope, String error) {
        private static Exchange error(String code) {
            return new Exchange(null, null, code);
        }
    }

    private static final class Login {
        private final byte[] deviceCode;
        private final String username;
        private final String scope;
        private final Instant expiresAt;
        private Instant nextPollAt;
        private Grant grant;
        private Boolean approved;

        private Login(String deviceCode, String username, String scope, Instant expiresAt, Instant nextPollAt) {
            this.deviceCode = deviceCode.getBytes(StandardCharsets.US_ASCII);
            this.username = username;
            this.scope = scope;
            this.expiresAt = expiresAt;
            this.nextPollAt = nextPollAt;
        }
    }
}
