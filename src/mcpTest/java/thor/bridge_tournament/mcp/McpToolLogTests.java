package thor.bridge_tournament.mcp;

import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.server.McpStatelessServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@ExtendWith(OutputCaptureExtension.class)
public class McpToolLogTests {
    @Test
    public void logsTargetAndOutcomeWithoutLoggingCredentialsOrUploadedContent(CapturedOutput output) {
        UUID actor = UUID.randomUUID();
        UUID tournament = UUID.randomUUID();
        String confirmation = UUID.randomUUID().toString();
        String toolName = "upload_tournament_file";
        SyncToolSpecification tool = McpToolLog.audit(McpToolCatalog.write(toolName, "Test", true,
                (user, args) -> Map.of("saved", true)));
        CallToolRequest request = new CallToolRequest(toolName, Map.of(
                "board_ref", Map.of("tournament_id", tournament.toString(), "board_number", 12),
                "confirmation_token", confirmation, "idempotency_key", "private-retry-key",
                "content_base64", "private-upload-content"));

        assertTrue(tool.callHandler().apply(McpTransportContext.create(Map.of(McpReadTools.ACTOR, actor)), request).isError());
        assertFalse(tool.callHandler().apply(McpTransportContext.create(
                Map.of(McpReadTools.ACTOR, actor, McpReadTools.WRITABLE, true)), request).isError());

        String logged = output.getAll();
        assertTrue(logged.contains("actor_id=" + actor));
        assertTrue(logged.contains("tournament_id=" + tournament));
        assertTrue(logged.contains("board_number=12"));
        assertTrue(logged.contains("outcome=rejected error_code=WRITE_SCOPE_REQUIRED"));
        assertTrue(logged.contains("outcome=handled"));
        assertFalse(logged.contains(confirmation));
        assertFalse(logged.contains("private-retry-key"));
        assertFalse(logged.contains("private-upload-content"));
    }
}
