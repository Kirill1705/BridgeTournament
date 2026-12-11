package thor.bridge_tournament.mcp;

import io.modelcontextprotocol.server.McpStatelessServerFeatures.SyncToolSpecification;

import java.util.List;

public interface McpExtendedCatalog {
    List<SyncToolSpecification> tools();
}
