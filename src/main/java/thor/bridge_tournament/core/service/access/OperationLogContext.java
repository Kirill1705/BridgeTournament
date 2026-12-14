package thor.bridge_tournament.core.service.access;

import org.slf4j.MDC;

/** Logging context shared by the entry adapters and the application services. */
public final class OperationLogContext {
    public static final String ID = "bridge_operation_id";
    public static final String CHANNEL = "bridge_channel";
    public static final String TELEGRAM = "telegram";
    public static final String MCP = "mcp";

    private OperationLogContext() {}

    public static Scope open(String channel, String operationId) {
        Scope previous = new Scope(MDC.get(CHANNEL), MDC.get(ID));
        set(CHANNEL, channel);
        set(ID, operationId);
        return previous;
    }

    private static void set(String key, String value) {
        if (value == null) MDC.remove(key);
        else MDC.put(key, value);
    }

    public static final class Scope implements AutoCloseable {
        private final String previousChannel;
        private final String previousId;

        private Scope(String previousChannel, String previousId) {
            this.previousChannel = previousChannel;
            this.previousId = previousId;
        }

        @Override
        public void close() {
            set(CHANNEL, previousChannel);
            set(ID, previousId);
        }
    }
}
