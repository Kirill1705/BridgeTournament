package thor.bridge_tournament.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.json.jackson2.JacksonMcpJsonMapper;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpStatelessSyncServer;
import io.modelcontextprotocol.server.transport.HttpServletStatelessServerTransport;
import io.modelcontextprotocol.server.transport.ServerTransportSecurityException;
import io.modelcontextprotocol.spec.McpSchema;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthentication;
import thor.bridge_tournament.core.port.dto.UserTournamentContextDto;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.mcp.auth.McpPendingProfile;
import thor.bridge_tournament.mcp.auth.McpSecurity;

import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

@Configuration(proxyBeanMethods = false)
@Profile(McpApplication.PROFILE)
public class McpTransportConfiguration {
    @Bean
    public HttpServletStatelessServerTransport mcpTransport(McpProperties properties,
                                                            ObjectProvider<UserIdentityService> identities) {
        return HttpServletStatelessServerTransport.builder()
                .messageEndpoint(McpRoutes.MCP)
                .jsonMapper(new JacksonMcpJsonMapper(new ObjectMapper()))
                .maxRequestSize(6 * 1024 * 1024)
                .httpHeaderValidator(headers -> {
                    List<String> origins = headers.getHeader(HttpHeaders.ORIGIN);
                    if (!origins.isEmpty() && !origins.equals(List.of(properties.issuer().toString()))) {
                        throw new ServerTransportSecurityException(HttpStatus.FORBIDDEN.value(), "Origin is not allowed");
                    }
                })
                .contextExtractor(request -> {
                    Authentication auth = (Authentication) request.getUserPrincipal();
                    Map<String, Object> metadata = new HashMap<>();
                    metadata.put(McpReadTools.WRITABLE, auth.getAuthorities().contains(McpSecurity.WRITE));
                    if (auth.getName().startsWith(McpPendingProfile.PREFIX) && auth instanceof BearerTokenAuthentication bearer) {
                        long telegramId = Long.parseLong(auth.getName().substring(McpPendingProfile.PREFIX.length()));
                        Object username = bearer.getTokenAttributes().get(McpSecurity.PENDING_USERNAME);
                        McpPendingProfile pending = new McpPendingProfile(telegramId, username instanceof String value ? value : null);
                        UserTournamentContextDto profile = identities.getObject().getTournamentContexts(List.of(pending.identity()))
                                .get(pending.identity());
                        if (profile != null && profile.userId() != null) metadata.put(McpReadTools.ACTOR, profile.userId());
                        else metadata.put(McpToolCatalog.PENDING_PROFILE, pending);
                    } else {
                        metadata.put(McpReadTools.ACTOR, UUID.fromString(auth.getName()));
                    }
                    return McpTransportContext.create(metadata);
                })
                .build();
    }

    @Bean
    public McpStatelessSyncServer mcpServer(HttpServletStatelessServerTransport transport, McpReadTools tools,
                                          List<McpExtendedCatalog> catalogs) {
        return McpServer.sync(transport)
                .serverInfo("BridgeTournament", "0.1.0")
                .capabilities(McpSchema.ServerCapabilities.builder().tools(false).build())
                .validateToolInputs(true)
                .tools(Stream.concat(tools.tools().stream(), catalogs.stream().flatMap(catalog -> catalog.tools().stream()))
                        .map(McpToolLog::audit)
                        .toList()).build();
    }

    @Bean
    public ServletRegistrationBean<HttpServletStatelessServerTransport> mcpServlet(HttpServletStatelessServerTransport transport) {
        ServletRegistrationBean<HttpServletStatelessServerTransport> registration = new ServletRegistrationBean<>(transport, McpRoutes.MCP);
        registration.setName("bridgeMcp");
        return registration;
    }
}
