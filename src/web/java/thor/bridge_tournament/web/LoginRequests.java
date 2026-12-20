package thor.bridge_tournament.web;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import thor.bridge_tournament.presentation.telegram.TelegramAccountTransferred;

import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

@Component
public class LoginRequests {
    public static final Duration LIFETIME = Duration.ofMinutes(5);
    private static final Logger LOG = LoggerFactory.getLogger(LoginRequests.class);
    private static final int CAPACITY = 1024;
    private final Map<UUID, Challenge> pending = new HashMap<>();
    private final Map<String, Window> limits = new HashMap<>();
    private final int requestsPerMinute;

    public LoginRequests(@Value("${bridge.web.requests-per-minute}") int requestsPerMinute) {
        if (requestsPerMinute < 1) throw new IllegalArgumentException("Лимит запросов должен быть положительным.");
        this.requestsPerMinute = requestsPerMinute;
    }

    public synchronized void checkRate(String address, Channel channel) {
        checkLimit(address, channel.name(), channel == Channel.TELEGRAM);
    }

    public synchronized void checkLookupRate(String address) {
        checkLimit("lookup:" + address, "lookup", false);
    }

    private void checkLimit(String address, String operation, boolean telegram) {
        cleanup();
        Window window = limits.get(address);
        boolean limited = window == null ? limits.size() >= CAPACITY : window.count() >= requestsPerMinute;
        if (limited || telegram && pending.size() >= CAPACITY) {
            LOG.info("web_login_throttled operation={}", operation);
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Слишком много запросов. Повторите через минуту.");
        }
        limits.put(address, window == null ? new Window(Instant.now().plusSeconds(60), 1)
                : new Window(window.end(), window.count() + 1));
    }

    public synchronized Ticket begin(String previous, Link link) {
        cancel(previous);
        UUID id = UUID.randomUUID();
        String key = id + "." + WebSecrets.token();
        var request = new Challenge(id, key, link);
        pending.put(id, request);
        LOG.info("web_telegram_started request_id={} purpose={} expires_at={}", request.auditId, request.purpose(), request.expiresAt);
        return new Ticket(key, request.view());
    }

    public synchronized View view(String key, String device) {
        Challenge request = find(key);
        return request != null && request.matchesDevice(device) ? request.view() : null;
    }

    public synchronized void cancel(String key) {
        Challenge request = find(key);
        if (request != null) {
            pending.remove(request.id);
            LOG.info("web_login_cancelled request_id={}", request.auditId);
        }
    }

    public synchronized Prompt bind(UUID id, long telegramId) {
        Challenge request = live(id);
        if (request == null || request.stage != Stage.TELEGRAM
                || request.link != null && request.link.expectedTelegramId() != null && request.link.expectedTelegramId() != telegramId
                || request.telegramId != null && request.telegramId != telegramId) return null;
        request.telegramId = telegramId;
        LOG.info("web_telegram_bound request_id={} telegram_id={}", request.auditId, telegramId);
        return new Prompt(request.auditId, request.purpose(), request.comparison);
    }

    public synchronized boolean decide(UUID id, long telegramId, String username, boolean approved) {
        Challenge request = live(id);
        if (request == null || request.stage != Stage.TELEGRAM || !Long.valueOf(telegramId).equals(request.telegramId)) return false;
        request.username = username;
        request.stage = approved ? Stage.APPROVED : Stage.DENIED;
        LOG.info("web_telegram_decided request_id={} telegram_id={} approved={}", request.auditId, telegramId, approved);
        return true;
    }

    public synchronized Proof poll(String key, String device) {
        Challenge request = find(key);
        if (request != null && !request.matchesDevice(device)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Подтвердите действие в исходном браузере.");
        }
        if (request != null && request.stage == Stage.TELEGRAM) return null;
        if (request != null && request.stage == Stage.DENIED) {
            pending.remove(request.id);
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Запрос отклонён в Telegram.");
        }
        return consume(require(key, Stage.APPROVED));
    }

    public synchronized Ticket registration(Proof proof) {
        UUID id = UUID.randomUUID();
        String key = id + "." + WebSecrets.token();
        var request = new Challenge(id, key, null);
        request.stage = Stage.REGISTER;
        request.telegramId = proof.telegramId();
        request.username = proof.username();
        pending.put(id, request);
        LOG.info("web_registration_pending request_id={} registration_id={}", proof.id(), request.auditId);
        return new Ticket(key, request.view());
    }

    public synchronized Proof takeRegistration(String key) {
        return consume(require(key, Stage.REGISTER));
    }

    @EventListener
    public synchronized void invalidate(TelegramAccountTransferred transfer) {
        pending.values().removeIf(request -> matchesTransfer(transfer, request.telegramId)
                || request.link != null && matchesTransfer(transfer, request.link.expectedTelegramId()));
    }

    private static boolean matchesTransfer(TelegramAccountTransferred transfer, Long id) {
        return id != null && (id == transfer.previousTelegramId() || id == transfer.newTelegramId());
    }

    @Scheduled(fixedDelay = 60000)
    public synchronized void cleanup() {
        Instant now = Instant.now();
        pending.values().removeIf(request -> !now.isBefore(request.expiresAt));
        limits.values().removeIf(window -> !now.isBefore(window.end()));
    }

    private Proof consume(Challenge request) {
        pending.remove(request.id);
        LOG.info("web_telegram_consumed request_id={} stage={}", request.auditId, request.stage);
        return new Proof(request.auditId, request.telegramId, request.username, request.link);
    }

    private Challenge require(String key, Stage stage) {
        Challenge request = find(key);
        if (request == null || request.stage != stage) {
            throw new ResponseStatusException(HttpStatus.GONE, "Время запроса истекло. Начните вход заново.");
        }
        return request;
    }

    private Challenge find(String key) {
        if (key == null) return null;
        int separator = key.indexOf('.');
        if (separator < 0) return null;
        try {
            Challenge request = live(UUID.fromString(key.substring(0, separator)));
            return request != null && MessageDigest.isEqual(request.secretHash, WebSecrets.hash(key)) ? request : null;
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    private Challenge live(UUID id) {
        Challenge request = pending.get(id);
        return request != null && Instant.now().isBefore(request.expiresAt) ? request : null;
    }

    public enum Channel { PASSWORD, TELEGRAM }

    public enum Stage { TELEGRAM, APPROVED, DENIED, REGISTER }

    public enum Purpose { LOGIN, ADD_PASSWORD, LINK_TELEGRAM }

    public record View(UUID id, Stage stage, Purpose purpose, String comparison, Instant expiresAt) {}

    public record Prompt(UUID requestId, Purpose purpose, String comparison) {}

    public record Link(UUID userId, byte[] deviceHash, Long expectedTelegramId, String passwordHash) {
        @Override
        public String toString() {
            return "Link[userId=" + userId + "]";
        }
    }

    public record Ticket(String key, View view) {}

    public record Proof(UUID id, long telegramId, String username, Link link) {}

    private record Window(Instant end, int count) {}

    private static final class Challenge {
        private final UUID id;
        private final UUID auditId = UUID.randomUUID();
        private final Link link;
        private final byte[] secretHash;
        private final String comparison = WebSecrets.comparisonCode();
        private final Instant expiresAt = Instant.now().plus(LIFETIME);
        private Stage stage = Stage.TELEGRAM;
        private Long telegramId;
        private String username;

        private Challenge(UUID id, String key, Link link) {
            this.id = id;
            this.secretHash = WebSecrets.hash(key);
            this.link = link;
        }

        private boolean matchesDevice(String device) {
            return link == null || device != null && MessageDigest.isEqual(link.deviceHash(), WebSecrets.hash(device));
        }

        private Purpose purpose() {
            if (link == null) return Purpose.LOGIN;
            return link.expectedTelegramId() == null ? Purpose.LINK_TELEGRAM : Purpose.ADD_PASSWORD;
        }

        private View view() {
            return new View(id, stage, purpose(), comparison, expiresAt);
        }
    }
}
