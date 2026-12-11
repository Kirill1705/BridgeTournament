package thor.bridge_tournament.mcp.write;

import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import thor.bridge_tournament.mcp.McpApplication;
import thor.bridge_tournament.mcp.McpToolCatalog.ToolError;
import thor.bridge_tournament.presentation.telegram.TelegramAccountTransferred;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

@Component
@Profile(McpApplication.PROFILE)
public class McpChangeApprovals {
    private static final Duration LIFETIME = Duration.ofMinutes(30);
    private static final int CAPACITY = 256;
    private final Map<UUID, Request> requests = new LinkedHashMap<>();

    public synchronized View create(UUID actor, String operation, Map<String, Object> arguments,
                                    Object snapshot, String summary) {
        Instant now = Instant.now();
        requests.values().removeIf(request -> !request.expiresAt.isAfter(now));
        if (requests.size() >= CAPACITY) throw new ToolError("PREVIEWS_BUSY", "Слишком много открытых предпросмотров. Повторите позже.");
        UUID id = UUID.randomUUID();
        Request request = new Request(id, actor, operation, Map.copyOf(arguments), snapshot, summary, now.plus(LIFETIME));
        requests.put(id, request);
        return request.view();
    }

    public View view(UUID actor, UUID id) {
        Request request = require(actor, id);
        synchronized (request) {
            return request.view();
        }
    }

    public boolean send(UUID actor, UUID id, long telegramId, Sender sender) {
        Request request = require(actor, id);
        synchronized (request) {
            if (request.status != Status.PREVIEW) return false;
            request.telegramId = telegramId;
            request.status = Status.PENDING;
            try {
                sender.send(request.view());
            } catch (RuntimeException error) {
                request.status = Status.PREVIEW;
                request.telegramId = 0;
                throw error;
            }
            return true;
        }
    }

    public boolean decide(UUID id, long telegramId, boolean approve) {
        Request request = get(id);
        if (request == null) return false;
        synchronized (request) {
            if (request.status != Status.PENDING || request.telegramId != telegramId) return false;
            request.status = approve ? Status.APPROVED : Status.REJECTED;
            return true;
        }
    }

    @EventListener
    public void invalidatePendingChangesAfterAccountChange(TelegramAccountTransferred change) {
        List<Request> pending;
        synchronized (this) {
            pending = List.copyOf(requests.values());
        }
        for (Request request : pending) {
            synchronized (request) {
                if (request.status == Status.PENDING && (request.telegramId == change.previousTelegramId()
                        || request.telegramId == change.newTelegramId())) {
                    request.status = Status.REJECTED;
                }
            }
        }
    }

    public Object apply(UUID actor, UUID id, String operation, Map<String, Object> arguments, Supplier<Object> apply) {
        Request request = require(actor, id);
        synchronized (request) {
            if (!request.operation.equals(operation) || !request.arguments.equals(arguments)) {
                throw new ToolError("CONFIRMATION_MISMATCH", "Подтверждение относится к другим параметрам. Создайте новый предпросмотр.");
            }
            if (request.status == Status.APPLIED) return request.result;
            if (request.status != Status.APPROVED) {
                throw new ToolError("CONFIRMATION_REQUIRED", "Дождитесь подтверждения этого изменения в Telegram.");
            }
            Object result = apply.get();
            request.result = result;
            request.status = Status.APPLIED;
            return result;
        }
    }

    public void verifySnapshot(UUID actor, UUID id, Object actual) {
        Request request = require(actor, id);
        if (!Objects.equals(request.snapshot, actual)) {
            throw new ToolError("PREVIEW_STALE", "Данные изменились после предпросмотра. Создайте новый запрос подтверждения.");
        }
    }

    private Request require(UUID actor, UUID id) {
        Request request = get(id);
        if (request == null || !request.actor.equals(actor)) {
            throw new ToolError("PREVIEW_UNAVAILABLE", "Предпросмотр недоступен или истёк.");
        }
        return request;
    }

    private synchronized Request get(UUID id) {
        Request request = requests.get(id);
        return request != null && request.expiresAt.isAfter(Instant.now()) ? request : null;
    }

    @FunctionalInterface
    public interface Sender {
        void send(View approval);
    }

    public enum Status { PREVIEW, PENDING, APPROVED, REJECTED, APPLIED }
    public record View(UUID confirmation_token, String operation, String summary, Status status) {}

    private static final class Request {
        private final UUID id;
        private final UUID actor;
        private final String operation;
        private final Map<String, Object> arguments;
        private final Object snapshot;
        private final String summary;
        private final Instant expiresAt;
        private Status status = Status.PREVIEW;
        private long telegramId;
        private Object result;

        private Request(UUID id, UUID actor, String operation, Map<String, Object> arguments,
                        Object snapshot, String summary, Instant expiresAt) {
            this.id = id;
            this.actor = actor;
            this.operation = operation;
            this.arguments = arguments;
            this.snapshot = snapshot;
            this.summary = summary;
            this.expiresAt = expiresAt;
        }

        private View view() {
            return new View(id, operation, summary, status);
        }
    }
}
