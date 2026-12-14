package thor.bridge_tournament.core.service.access;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import thor.bridge_tournament.core.exception.AccountLinkException;
import thor.bridge_tournament.core.exception.BoardDealStateException;
import thor.bridge_tournament.core.exception.BoardEntryStateException;
import thor.bridge_tournament.core.exception.DomainException;
import thor.bridge_tournament.core.exception.TeamMembershipException;
import thor.bridge_tournament.core.exception.TournamentAccessException;
import thor.bridge_tournament.core.exception.TournamentModeException;
import thor.bridge_tournament.core.exception.TournamentParticipationException;
import thor.bridge_tournament.core.exception.TournamentSelectionChangedException;
import thor.bridge_tournament.core.exception.TournamentStateException;

import java.lang.reflect.RecordComponent;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.StringJoiner;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

public final class InputPortLog {
    private static final Logger LOG = LoggerFactory.getLogger(InputPortLog.class);
    private static final Pattern SENSITIVE = Pattern.compile(
            "password|passphrase|passcode|credential|secret|token|apikey|base64|pbn|rawbody|content|photo"
                    + "|(?:^|upload|image|attachment)files?(?:id|name|$)|(?:^|previous|restored)hand$|^deal$");
    private static final Pattern CONTROL = Pattern.compile("[\\p{Cntrl}\\p{Cf}]");
    private static final int MAX_TEXT = 160;
    private static final int MAX_OUTPUT = 2200;
    private static final int MAX_ITEMS = 4;
    private static final int MAX_DEPTH = 4;
    private static final String REDACTED = "<redacted>";

    private InputPortLog() {}

    public static <T, E extends Throwable> T call(String port, String method, List<Argument> arguments,
                                                  Operation<T, E> operation) throws E {
        if (!LOG.isInfoEnabled()) return operation.run();
        String callId = UUID.randomUUID().toString();
        String parent = MDC.get(OperationLogContext.ID);
        String operationId = parent == null ? callId : parent;
        String channel = MDC.get(OperationLogContext.CHANNEL);
        long start = System.nanoTime();
        try (OperationLogContext.Scope scope = OperationLogContext.open(channel, operationId)) {
            StringJoiner loggedArguments = new StringJoiner(", ", "{", "}");
            for (Argument argument : arguments) {
                loggedArguments.add(argument.name() + "=" + safeValue(argument.name(), argument.value()));
            }
            LOG.info("input_port_called port={} method={} operation_id={} port_call_id={} channel={} arguments={}",
                    port, method, operationId, callId, channel, truncate(loggedArguments.toString(), MAX_OUTPUT));
            try {
                T result = operation.run();
                LOG.info("input_port_finished port={} method={} operation_id={} port_call_id={} channel={} outcome=returned elapsed_ms={} result={}",
                        port, method, operationId, callId, channel, elapsed(start), safeValue(method, result));
                return result;
            } catch (Throwable error) {
                LOG.info("input_port_finished port={} method={} operation_id={} port_call_id={} channel={} outcome={} elapsed_ms={} error_type={} reason={}",
                        port, method, operationId, callId, channel, error instanceof DomainException ? "rejected" : "failed",
                        elapsed(start), error.getClass().getSimpleName(), reason(error));
                throw error;
            }
        }
    }

    private static Object reason(Throwable error) {
        return switch (error) {
            case BoardEntryStateException board -> board.getReason();
            case BoardDealStateException deal -> deal.getReason();
            case TournamentParticipationException participation -> participation.getReason();
            case TournamentAccessException access -> access.getReason();
            case TournamentModeException mode -> mode.getRequirement();
            case TournamentStateException state -> state.getOperation() + "@" + state.getStatus();
            case TournamentSelectionChangedException selection -> "expected=" + selection.getExpected() + ", selected=" + selection.getCurrent();
            case TeamMembershipException team -> team.getReason();
            case AccountLinkException link -> link.getReason();
            default -> null;
        };
    }

    private static long elapsed(long start) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }

    private static String safeValue(String name, Object value) {
        try {
            return truncate(describe(name, value, 0), MAX_OUTPUT);
        } catch (ReflectiveOperationException | RuntimeException error) {
            return "<unavailable>";
        }
    }

    private static String describe(String name, Object value, int depth) throws ReflectiveOperationException {
        if (value == null) return "null";
        String field = name.toLowerCase(Locale.ROOT);
        if (SENSITIVE.matcher(field).find() || field.equals("gethandforentry")) return REDACTED;
        return switch (value) {
            case UUID id -> id.toString();
            case Enum<?> option -> option.name();
            case Boolean flag -> flag.toString();
            case Number number -> truncate(number.toString(), MAX_TEXT);
            case CharSequence text -> quote(text);
            case Optional<?> option -> depth >= MAX_DEPTH ? "Optional" : describe(name, option.orElse(null), depth + 1);
            case Collection<?> items -> collection(items, depth);
            case Map<?, ?> map -> mapping(map, depth);
            case Record record -> record(record, depth);
            default -> "<" + value.getClass().getSimpleName() + ">";
        };
    }

    private static String collection(Collection<?> items, int depth) throws ReflectiveOperationException {
        if (depth >= MAX_DEPTH) return "size=" + items.size();
        StringJoiner entries = new StringJoiner(", ", "[", "]");
        int index = 0;
        for (Object item : items) {
            if (index++ == MAX_ITEMS) break;
            entries.add(describe("", item, depth + 1));
        }
        if (items.size() > MAX_ITEMS) entries.add("… size=" + items.size());
        return entries.toString();
    }

    private static String mapping(Map<?, ?> map, int depth) throws ReflectiveOperationException {
        if (depth >= MAX_DEPTH) return "size=" + map.size();
        StringJoiner entries = new StringJoiner(", ", "{", "}");
        int index = 0;
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (index++ == MAX_ITEMS) break;
            Object key = entry.getKey();
            String field = key instanceof String label ? label : "";
            entries.add(describe("", key, depth + 1) + "=" + describe(field, entry.getValue(), depth + 1));
        }
        if (map.size() > MAX_ITEMS) entries.add("… size=" + map.size());
        return entries.toString();
    }

    private static String record(Record record, int depth) throws ReflectiveOperationException {
        Class<?> type = record.getClass();
        if (depth >= MAX_DEPTH || !type.getPackageName().startsWith("thor.bridge_tournament.core.")) {
            return "<" + type.getSimpleName() + ">";
        }
        StringJoiner values = new StringJoiner(", ", type.getSimpleName() + "[", "]");
        for (RecordComponent component : type.getRecordComponents()) {
            values.add(component.getName() + "=" + describe(component.getName(), component.getAccessor().invoke(record), depth + 1));
        }
        return values.toString();
    }

    private static String quote(CharSequence text) {
        String bounded = text.subSequence(0, Math.min(MAX_TEXT, text.length())).toString();
        String safe = CONTROL.matcher(bounded).replaceAll(" ").replace("\\", "\\\\").replace("\"", "\\\"");
        return "\"" + safe + (text.length() > MAX_TEXT ? "…" : "") + "\"";
    }

    private static String truncate(String value, int limit) {
        return value.length() > limit ? value.substring(0, limit) + "…" : value;
    }

    public record Argument(String name, Object value) {}

    @FunctionalInterface
    public interface Operation<T, E extends Throwable> {
        T run() throws E;
    }
}
