package thor.bridge_tournament.mcp;

public final class McpRoutes {
    public static final String MCP = "/mcp";
    public static final String AUTH_START = "/auth/telegram/start";
    public static final String AUTH_TOKEN = "/auth/telegram/token";
    public static final String RESOURCE_METADATA_ROOT = "/.well-known/oauth-protected-resource";
    public static final String RESOURCE_METADATA = RESOURCE_METADATA_ROOT + MCP;

    private McpRoutes() {}
}
