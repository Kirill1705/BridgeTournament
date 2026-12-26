package thor.bridge_tournament.mcp;

import io.modelcontextprotocol.server.McpStatelessServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import thor.bridge_tournament.core.service.access.OperationLogContext;
import thor.bridge_tournament.mcp.auth.McpPendingProfile;
import thor.bridge_tournament.mcp.write.McpBoardChanges.EntryOutcome;
import thor.bridge_tournament.mcp.write.McpJobTools;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

public final class McpToolLog {
    public static final String CALL_ID = "mcp_call_id";
    private static final Logger LOG = LoggerFactory.getLogger(McpToolLog.class);
    private static final Pattern IDENTIFIER = Pattern.compile("[0-9a-fA-F-]{36}");
    private static final Pattern LABEL = Pattern.compile("[A-Za-z][A-Za-z0-9_/.-]{0,63}");
    private static final List<String> IDS = List.of("tournament_id", "tournamentId", "actor_id", "user_id", "player_id", "director_id",
            "replacement_id", "opponent_pair_id", "pair_id", "ns_pair_id", "ew_pair_id", "first_pair_id",
            "second_pair_id", "partner_pair_id", "partner_id", "team_id", "opponent_team_id", "meeting_id",
            "entry_id", "template_id", "job_id");
    private static final List<String> NUMBERS = List.of("board_id", "board_number", "board_count", "round_number",
            "table_number", "pairs_count", "rounds_count", "expected_revision", "removed", "removed_drafts", "skipped_approved_conflicts", "imported");
    private static final List<String> LABELS = List.of("as_role", "kind", "status", "scoring", "direction", "format",
            "transition", "pair_side", "decision", "conflict_policy", "operation", "media_type", "outcome");

    private McpToolLog() {}

    public static SyncToolSpecification audit(SyncToolSpecification specification) {
        return new SyncToolSpecification(specification.tool(), (context, request) -> {
            UUID callId = UUID.randomUUID();
            Object actor = context.get(McpReadTools.ACTOR);
            Long telegramId = context.get(McpToolCatalog.PENDING_PROFILE) instanceof McpPendingProfile pending
                    ? pending.telegramId() : null;
            boolean writable = Boolean.TRUE.equals(context.get(McpReadTools.WRITABLE));
            String tool = specification.tool().name();
            Map<String, Object> arguments = contextDetails(request.arguments());
            long start = System.nanoTime();
            LOG.info("mcp_tool_received call_id={} tool={} actor_id={} pending_telegram_id={} write_scope={} arguments={}",
                    callId, tool, actor, telegramId, writable, arguments);
            try (MDC.MDCCloseable ignored = MDC.putCloseable(CALL_ID, callId.toString());
                 OperationLogContext.Scope scope = OperationLogContext.open(OperationLogContext.MCP, callId.toString())) {
                CallToolResult result = specification.callHandler().apply(context, request);
                boolean rejected = Boolean.TRUE.equals(result.isError());
                Object code = rejected && result.structuredContent() instanceof Map<?, ?> error ? error.get("code") : null;
                String outcome = !rejected ? "handled" : "INTERNAL_ERROR".equals(code) ? "failed" : "rejected";
                LOG.info("mcp_tool_finished call_id={} tool={} actor_id={} outcome={} error_code={} elapsed_ms={} result={}",
                        callId, tool, actor, outcome, code, elapsed(start), resultDetails(result.structuredContent()));
                return result;
            } catch (RuntimeException error) {
                LOG.warn("mcp_tool_finished call_id={} tool={} actor_id={} outcome=failed error_type={} elapsed_ms={}",
                        callId, tool, actor, error.getClass().getSimpleName(), elapsed(start));
                throw error;
            }
        });
    }

    private static long elapsed(long start) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }

    private static Map<String, Object> contextDetails(Map<?, ?> values) {
        if (values == null) return Map.of();
        Map<String, Object> result = withTarget(values);
        if (values.get("arguments") instanceof Map<?, ?> previewArguments) {
            result.put("preview_arguments", withTarget(previewArguments));
        }
        result.put("confirmation_provided", values.containsKey("confirmation_token"));
        result.put("retry_key_provided", values.containsKey("idempotency_key"));
        return result;
    }

    private static Map<String, Object> withTarget(Map<?, ?> arguments) {
        Map<String, Object> result = details(arguments);
        for (String key : List.of("board_ref", "meeting", "partner")) {
            if (arguments.get(key) instanceof Map<?, ?> nested) result.put(key, details(nested));
        }
        return result;
    }

    private static Map<String, Object> resultDetails(Object result) {
        if (result instanceof EntryOutcome entry) {
            return Map.of("entry_id", entry.entry_id(), "revision", entry.revision(), "status", entry.status());
        }
        if (result instanceof McpJobTools.View job) {
            return Map.of("job_id", job.job_id(), "status", job.status());
        }
        return result instanceof Map<?, ?> values ? details(values) : Map.of();
    }

    private static Map<String, Object> details(Map<?, ?> values) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (values == null) return result;
        for (String field : IDS) {
            Object value = values.get(field);
            if (value instanceof UUID || value instanceof String text && IDENTIFIER.matcher(text).matches()) result.put(field, value);
        }
        for (String field : NUMBERS) {
            Object value = values.get(field);
            if (value instanceof Integer || value instanceof Long) result.put(field, value);
        }
        for (String field : List.of("team", "invite", "invitation_requested", "removedExistingResult")) {
            if (values.get(field) instanceof Boolean value) result.put(field, value);
        }
        for (String field : LABELS) {
            Object value = values.get(field);
            if (value instanceof Enum<?> || value instanceof String text && LABEL.matcher(text).matches()) result.put(field, value);
        }
        return result;
    }
}
