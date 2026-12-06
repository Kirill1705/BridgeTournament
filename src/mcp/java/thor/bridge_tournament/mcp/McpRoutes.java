package thor.bridge_tournament.mcp;

public final class McpRoutes {
    public static final String MCP = "/mcp";
    public static final String LOGIN = MCP + "/login";
    public static final String COMPLETE_LOGIN = LOGIN + "/continue";
    public static final String COMPLETE_LOGIN_SCRIPT = LOGIN + "/continue.js";
    public static final String SEND_LOGIN = LOGIN + "/send";
    public static final String LOGIN_STATE = LOGIN + "/state";
    public static final String AUTHORIZE = "/oauth2/authorize";
    public static final String TOKEN = "/oauth2/token";
    public static final String RESOURCE_METADATA_ROOT = "/.well-known/oauth-protected-resource";
    public static final String RESOURCE_METADATA = RESOURCE_METADATA_ROOT + MCP;

    private McpRoutes() {}
}
