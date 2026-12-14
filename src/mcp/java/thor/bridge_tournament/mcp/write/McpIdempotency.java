package thor.bridge_tournament.mcp.write;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import thor.bridge_tournament.mcp.McpApplication;
import thor.bridge_tournament.mcp.McpToolLog;
import thor.bridge_tournament.mcp.McpToolCatalog.ToolError;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

@Component
@Profile(McpApplication.PROFILE)
public class McpIdempotency {
    private static final Logger LOG = LoggerFactory.getLogger(McpIdempotency.class);
    private static final Duration LIFETIME = Duration.ofHours(1);
    private static final int CAPACITY = 1024;
    private final Map<Key, Replay> replays = new HashMap<>();

    public Object apply(UUID actor, String operation, String key, Map<String, Object> arguments, Supplier<Object> work) {
        if (key == null) return work.get();
        if (actor == null || key.length() > 128) {
            throw new ToolError("INVALID_IDEMPOTENCY_KEY", "Ключ повтора до 128 символов доступен зарегистрированным пользователям.");
        }
        Replay replay = get(new Key(actor, operation, key), arguments);
        synchronized (replay) {
            if (!replay.arguments.equals(arguments)) {
                throw new ToolError("IDEMPOTENCY_MISMATCH", "Ключ повтора уже связан с другими параметрами.");
            }
            if (replay.done) {
                LOG.info("mcp_operation_replayed call_id={} actor_id={} operation={}", MDC.get(McpToolLog.CALL_ID), actor, operation);
                return replay.result;
            }
            Object result = work.get();
            replay.result = result;
            replay.done = true;
            return result;
        }
    }

    private synchronized Replay get(Key key, Map<String, Object> arguments) {
        Instant now = Instant.now();
        replays.values().removeIf(item -> !item.expiresAt.isAfter(now));
        Replay replay = replays.get(key);
        if (replay != null) return replay;
        if (replays.size() >= CAPACITY) throw new ToolError("RETRIES_BUSY", "Хранилище повторов занято.");
        Replay created = new Replay(Map.copyOf(arguments), now.plus(LIFETIME));
        replays.put(key, created);
        return created;
    }

    private record Key(UUID actor, String operation, String value) {}

    private static final class Replay {
        private final Map<String, Object> arguments;
        private final Instant expiresAt;
        private boolean done;
        private Object result;

        private Replay(Map<String, Object> arguments, Instant expiresAt) {
            this.arguments = arguments;
            this.expiresAt = expiresAt;
        }
    }
}
