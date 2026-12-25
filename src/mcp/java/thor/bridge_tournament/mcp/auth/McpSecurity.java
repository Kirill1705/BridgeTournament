package thor.bridge_tournament.mcp.auth;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.DefaultOAuth2AuthenticatedPrincipal;
import org.springframework.security.oauth2.server.resource.introspection.BadOpaqueTokenException;
import org.springframework.security.oauth2.server.resource.introspection.OpaqueTokenIntrospector;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import thor.bridge_tournament.mcp.McpApplication;
import thor.bridge_tournament.mcp.McpProperties;
import thor.bridge_tournament.mcp.McpRoutes;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Configuration(proxyBeanMethods = false)
@Profile(McpApplication.PROFILE)
@EnableConfigurationProperties(McpProperties.class)
public class McpSecurity {
    public static final String READ_SCOPE = "bridge:read";
    public static final String WRITE_SCOPE = "bridge:write";
    public static final String READ_WRITE_SCOPE = READ_SCOPE + " " + WRITE_SCOPE;
    public static final String PENDING_USERNAME = "telegram_username";
    private static final Pattern RESOURCE_METADATA_PARAMETER = Pattern.compile("resource_metadata=\"[^\"]*\"$");
    private static final SimpleGrantedAuthority READ = new SimpleGrantedAuthority("SCOPE_" + READ_SCOPE);
    public static final SimpleGrantedAuthority WRITE = new SimpleGrantedAuthority("SCOPE_" + WRITE_SCOPE);

    @Bean
    public McpAuthorizations mcpAuthorizations(JdbcClient jdbc, McpProperties properties) {
        return new McpAuthorizations(jdbc, properties.resource());
    }

    @Bean
    public OpaqueTokenIntrospector mcpIntrospector(McpProperties properties, McpAuthorizations authorizations) {
        return token -> {
            McpAuthorizations.GrantedAccess access = authorizations.find(token).filter(grant -> grant.scopes().contains(READ_SCOPE))
                    .orElseThrow(() -> new BadOpaqueTokenException("Invalid MCP access token"));
            Map<String, Object> attributes = new HashMap<>();
            attributes.put("sub", access.subject());
            attributes.put("aud", List.of(properties.resource()));
            if (access.telegramUsername() != null) attributes.put(PENDING_USERNAME, access.telegramUsername());
            return new DefaultOAuth2AuthenticatedPrincipal(access.subject(), attributes,
                    access.scopes().contains(WRITE_SCOPE) ? List.of(READ, WRITE) : List.of(READ));
        };
    }

    @Bean
    @Order(1)
    public SecurityFilterChain mcpResource(HttpSecurity http, McpProperties properties) throws Exception {
        BearerTokenAuthenticationEntryPoint bearer = new BearerTokenAuthenticationEntryPoint();
        String resourceMetadata = "resource_metadata=\"" + properties.issuer() + McpRoutes.RESOURCE_METADATA_ROOT + "\"";
        return http.securityMatcher(McpRoutes.MCP)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(AbstractHttpConfigurer::disable)
                .csrf(AbstractHttpConfigurer::disable)
                .authorizeHttpRequests(requests -> requests.anyRequest().hasAuthority(READ.getAuthority()))
                .oauth2ResourceServer(resource -> resource.opaqueToken(opaque -> {})
                        .authenticationEntryPoint((request, response, error) -> {
                            bearer.commence(request, response, error);
                            String challenge = response.getHeader(HttpHeaders.WWW_AUTHENTICATE);
                            String configuredChallenge = RESOURCE_METADATA_PARAMETER.matcher(challenge)
                                    .replaceFirst(Matcher.quoteReplacement(resourceMetadata));
                            response.setHeader(HttpHeaders.WWW_AUTHENTICATE, configuredChallenge + ", scope=\"" + READ_SCOPE + "\"");
                        }))
                .build();
    }

    @Bean
    @Order(2)
    public SecurityFilterChain mcpPublicEndpoints(HttpSecurity http, Environment environment) throws Exception {
        if (environment.matchesProfiles("web")) {
            http.securityMatcher(McpRoutes.RESOURCE_METADATA, McpRoutes.RESOURCE_METADATA_ROOT,
                    McpRoutes.AUTH_START, McpRoutes.AUTH_TOKEN);
        }
        return http.authorizeHttpRequests(requests -> requests
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.GET, McpRoutes.RESOURCE_METADATA, McpRoutes.RESOURCE_METADATA_ROOT).permitAll()
                        .requestMatchers(HttpMethod.POST, McpRoutes.AUTH_START, McpRoutes.AUTH_TOKEN).permitAll()
                        .anyRequest().denyAll())
                .exceptionHandling(errors -> errors.authenticationEntryPoint((request, response, error) ->
                        response.setStatus(HttpServletResponse.SC_FORBIDDEN)))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(AbstractHttpConfigurer::disable)
                .csrf(csrf -> csrf.ignoringRequestMatchers(McpRoutes.AUTH_START, McpRoutes.AUTH_TOKEN))
                .build();
    }
}
