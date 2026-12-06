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
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@Configuration(proxyBeanMethods = false)
@Profile(McpApplication.PROFILE)
public class McpTransportConfiguration {
    @Bean
    public HttpServletStatelessServerTransport mcpTransport(McpProperties properties) {
        return HttpServletStatelessServerTransport.builder()
                .messageEndpoint(McpRoutes.MCP)
                .jsonMapper(new JacksonMcpJsonMapper(new ObjectMapper()))
                .maxRequestSize(64 * 1024)
                .httpHeaderValidator(headers -> {
                    List<String> origins = headers.getHeader(HttpHeaders.ORIGIN);
                    if (!origins.isEmpty() && !origins.equals(List.of(properties.issuer().toString()))) {
                        throw new ServerTransportSecurityException(HttpStatus.FORBIDDEN.value(), "Origin is not allowed");
                    }
                })
                .contextExtractor(request -> McpTransportContext.create(
                        Map.of(McpReadTools.ACTOR, UUID.fromString(request.getUserPrincipal().getName()))))
                .build();
    }

    @Bean
    public McpStatelessSyncServer mcpServer(HttpServletStatelessServerTransport transport, McpReadTools tools) {
        return McpServer.sync(transport)
                .serverInfo("BridgeTournament", "0.1.0")
                .capabilities(McpSchema.ServerCapabilities.builder().tools(false).build())
                .validateToolInputs(true)
                .tools(tools.tools()).build();
    }

    @Bean
    public ServletRegistrationBean<HttpServletStatelessServerTransport> mcpServlet(
            HttpServletStatelessServerTransport transport, McpStatelessSyncServer server) {
        ServletRegistrationBean<HttpServletStatelessServerTransport> registration = new ServletRegistrationBean<>(transport, McpRoutes.MCP);
        registration.setName("bridgeMcp");
        return registration;
    }
}
