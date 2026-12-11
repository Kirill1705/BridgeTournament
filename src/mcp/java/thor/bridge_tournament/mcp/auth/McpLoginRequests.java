package thor.bridge_tournament.mcp.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import thor.bridge_tournament.mcp.McpApplication;
import thor.bridge_tournament.mcp.McpProperties;
import thor.bridge_tournament.presentation.telegram.TelegramAccountTransferred;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Component
@Profile(McpApplication.PROFILE)
public class McpLoginRequests {
    private static final int CAPACITY = 256;
    private static final Duration NOTIFICATION_INTERVAL = Duration.ofMinutes(1);
    private static final String BROWSER_REQUEST = McpLoginRequests.class.getName() + ".request";

    private final Map<UUID, LoginRequest> requests = new LinkedHashMap<>();
    private final Map<Long, Instant> recentNotifications = new HashMap<>();
    private final Clock clock;
    private final Duration lifetime;
    private final SecureRandom random = new SecureRandom();

    @Autowired
    public McpLoginRequests(McpProperties properties) {
        this(Clock.systemUTC(), properties.loginTimeout());
    }

    public McpLoginRequests(Clock clock, Duration lifetime) {
        this.clock = clock;
        this.lifetime = lifetime;
    }

    public synchronized boolean start(HttpServletRequest request, String clientName, String redirectUri, String state,
                                      String usernameHint) {
        return start(request, clientName, redirectUri, state, usernameHint, false);
    }

    public synchronized boolean start(HttpServletRequest request, String clientName, String redirectUri, String state,
                                      String usernameHint, boolean writable) {
        LoginRequest existing = fromBrowser(request);
        if (existing != null && existing.authorizationQuery.equals(request.getQueryString())) return true;
        if (existing != null) requests.remove(existing.id);
        Instant now = clock.instant();
        requests.values().removeIf(value -> !value.expiresAt.isAfter(now));
        if (requests.size() >= CAPACITY) return false;
        UUID id = UUID.randomUUID();
        String checkCode = String.format(Locale.ROOT, "%06d", random.nextInt(1_000_000));
        LoginRequest login = new LoginRequest(id, checkCode, clientName, request.getQueryString(), redirectUri, state,
                usernameHint, writable, now.plus(lifetime));
        requests.put(id, login);
        request.getSession().setAttribute(BROWSER_REQUEST, id);
        return true;
    }

    public synchronized View browserView(HttpServletRequest request) {
        LoginRequest login = fromBrowser(request);
        return login == null ? null : login.view();
    }

    public synchronized UUID claimBrowserNotification(HttpServletRequest request) {
        LoginRequest login = fromBrowser(request);
        if (login == null || login.status != Status.WAITING || login.notificationRequested) return null;
        login.notificationRequested = true;
        return login.id;
    }

    public synchronized boolean allowNotification(long telegramId) {
        Instant now = clock.instant();
        recentNotifications.values().removeIf(until -> !until.isAfter(now));
        if (recentNotifications.containsKey(telegramId)) return false;
        recentNotifications.put(telegramId, now.plus(NOTIFICATION_INTERVAL));
        return true;
    }

    public synchronized View requestConsent(UUID id, long telegramId, UUID userId, String accountName) {
        return requestConsent(id, telegramId, userId, accountName, null);
    }

    public synchronized View requestConsent(UUID id, long telegramId, UUID userId, String accountName, String username) {
        LoginRequest login = get(id);
        if (login != null && userId == null && !login.writable) return null;
        if (login == null) return null;
        if (login.status == Status.TELEGRAM_OPENED && login.telegramId == telegramId) return login.view();
        if (login.status != Status.WAITING) return null;
        login.username = username;
        return login.open(telegramId, userId, accountName);
    }

    public synchronized boolean canRegister(UUID id) {
        LoginRequest login = get(id);
        return login != null && login.writable;
    }

    public synchronized View openBrowserNotification(UUID id, long telegramId, UUID userId, String accountName) {
        LoginRequest login = get(id);
        if (login == null || login.status != Status.WAITING || !login.notificationRequested) return null;
        return login.open(telegramId, userId, accountName);
    }

    public synchronized void resetUnsentNotification(UUID id, long telegramId) {
        LoginRequest login = get(id);
        if (login == null || login.status != Status.TELEGRAM_OPENED || login.telegramId != telegramId) return;
        login.status = Status.WAITING;
        login.telegramId = 0;
        login.userId = null;
        login.accountName = null;
    }

    public synchronized boolean decide(UUID id, long telegramId, boolean allow) {
        LoginRequest login = get(id);
        if (login == null || login.status != Status.TELEGRAM_OPENED || login.telegramId != telegramId) return false;
        login.status = allow ? Status.APPROVED : Status.DENIED;
        return true;
    }

    @EventListener
    public synchronized void invalidateLoginsAfterAccountChange(TelegramAccountTransferred change) {
        requests.values().removeIf(login -> login.telegramId == change.previousTelegramId()
                || login.telegramId == change.newTelegramId());
    }

    public synchronized String prepareAuthorization(HttpServletRequest request) {
        LoginRequest login = fromBrowser(request);
        if (login == null || login.status != Status.APPROVED) return null;
        login.status = Status.READY;
        return login.authorizationQuery;
    }

    public synchronized View finishDenial(HttpServletRequest request) {
        LoginRequest login = fromBrowser(request);
        if (login == null || login.status != Status.DENIED) return null;
        consume(request, login);
        return login.view();
    }

    public synchronized LoginIdentity redeem(HttpServletRequest request) {
        LoginRequest login = fromBrowser(request);
        if (login == null || login.status != Status.READY
                || !login.authorizationQuery.equals(request.getQueryString())) return null;
        consume(request, login);
        request.changeSessionId();
        return new LoginIdentity(login.userId, login.telegramId, login.username);
    }

    private void consume(HttpServletRequest request, LoginRequest login) {
        requests.remove(login.id);
        request.getSession(false).removeAttribute(BROWSER_REQUEST);
    }

    private LoginRequest fromBrowser(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        return session != null && session.getAttribute(BROWSER_REQUEST) instanceof UUID id ? get(id) : null;
    }

    private LoginRequest get(UUID id) {
        LoginRequest login = requests.get(id);
        if (login != null && !login.expiresAt.isAfter(clock.instant())) {
            requests.remove(id);
            return null;
        }
        return login;
    }

    public enum Status { WAITING, TELEGRAM_OPENED, APPROVED, DENIED, READY }

    public record LoginIdentity(UUID userId, long telegramId, String username) {}

    public record View(UUID id, String checkCode, String clientName, String accountName,
                       String redirectUri, String oauthState, String usernameHint, boolean notificationRequested,
                       boolean writable, Status status) {}

    private static final class LoginRequest {
        private final UUID id;
        private final String checkCode;
        private final String clientName;
        private final String authorizationQuery;
        private final String redirectUri;
        private final String oauthState;
        private final String usernameHint;
        private final boolean writable;
        private final Instant expiresAt;
        private long telegramId;
        private UUID userId;
        private String accountName;
        private String username;
        private boolean notificationRequested;
        private Status status = Status.WAITING;

        private LoginRequest(UUID id, String checkCode, String clientName, String authorizationQuery,
                             String redirectUri, String oauthState, String usernameHint, boolean writable, Instant expiresAt) {
            this.id = id;
            this.checkCode = checkCode;
            this.clientName = clientName;
            this.authorizationQuery = authorizationQuery;
            this.redirectUri = redirectUri;
            this.oauthState = oauthState;
            this.usernameHint = usernameHint;
            this.writable = writable;
            this.expiresAt = expiresAt;
        }

        private View open(long telegramId, UUID userId, String accountName) {
            this.telegramId = telegramId;
            this.userId = userId;
            this.accountName = accountName;
            status = Status.TELEGRAM_OPENED;
            return view();
        }

        private View view() {
            return new View(id, checkCode, clientName, accountName, redirectUri, oauthState, usernameHint,
                    notificationRequested, writable, status);
        }
    }
}
