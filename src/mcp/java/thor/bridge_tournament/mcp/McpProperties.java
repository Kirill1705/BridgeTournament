package thor.bridge_tournament.mcp;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;
import java.time.Duration;
import java.util.Set;

@ConfigurationProperties("bridge.mcp")
public record McpProperties(URI issuer, Duration loginTimeout) {
    private static final Set<String> LOOPBACK_HOSTS = Set.of("localhost", "127.0.0.1", "[::1]");

    public McpProperties {
        if (issuer == null || !secureOrLoopback(issuer) || !issuer.getRawPath().isEmpty() || issuer.getRawQuery() != null) {
            throw new IllegalArgumentException("bridge.mcp.issuer must be an HTTPS origin or an HTTP loopback origin");
        }
        if (loginTimeout == null || loginTimeout.isNegative() || loginTimeout.isZero()) {
            throw new IllegalArgumentException("bridge.mcp.login-timeout must be positive");
        }
    }

    public String resource() {
        return issuer + McpRoutes.MCP;
    }

    private static boolean secureOrLoopback(URI uri) {
        return uri.getHost() != null && uri.getUserInfo() == null && uri.getRawFragment() == null
                && ("https".equals(uri.getScheme()) || ("http".equals(uri.getScheme()) && LOOPBACK_HOSTS.contains(uri.getHost())));
    }
}
