package thor.bridge_tournament.mcp.auth;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.annotation.web.configurers.oauth2.server.authorization.OAuth2AuthorizationServerConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.DefaultOAuth2AuthenticatedPrincipal;
import org.springframework.security.oauth2.server.authorization.InMemoryOAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.client.InMemoryRegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.settings.AuthorizationServerSettings;
import org.springframework.security.oauth2.server.authorization.settings.ClientSettings;
import org.springframework.security.oauth2.server.authorization.settings.OAuth2TokenFormat;
import org.springframework.security.oauth2.server.authorization.settings.TokenSettings;
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenClaimsContext;
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenCustomizer;
import org.springframework.security.oauth2.server.resource.introspection.BadOpaqueTokenException;
import org.springframework.security.oauth2.server.resource.introspection.OpaqueTokenIntrospector;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.NullSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import thor.bridge_tournament.mcp.McpApplication;
import thor.bridge_tournament.mcp.McpProperties;
import thor.bridge_tournament.mcp.McpRoutes;

import java.time.Duration;
import java.util.List;

@Configuration(proxyBeanMethods = false)
@Profile(McpApplication.PROFILE)
@EnableConfigurationProperties(McpProperties.class)
public class McpSecurity {
    public static final String READ_SCOPE = "bridge:read";
    private static final SimpleGrantedAuthority READ = new SimpleGrantedAuthority("SCOPE_" + READ_SCOPE);

    @Bean
    public RegisteredClientRepository mcpClients(McpProperties properties) {
        RegisteredClient client = RegisteredClient.withId(properties.clientId())
                .clientId(properties.clientId())
                .clientName(properties.clientName())
                .clientAuthenticationMethod(ClientAuthenticationMethod.NONE)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUris(uris -> properties.redirectUris().forEach(uri -> uris.add(uri.toASCIIString())))
                .scope(READ_SCOPE)
                .clientSettings(ClientSettings.builder().requireProofKey(true).requireAuthorizationConsent(false).build())
                .tokenSettings(TokenSettings.builder()
                        .accessTokenFormat(OAuth2TokenFormat.REFERENCE)
                        .accessTokenTimeToLive(Duration.ofHours(1))
                        .build())
                .build();
        return new InMemoryRegisteredClientRepository(client);
    }

    @Bean
    public AuthorizationServerSettings mcpAuthorizationSettings(McpProperties properties) {
        return AuthorizationServerSettings.builder().issuer(properties.issuer().toString())
                .authorizationEndpoint(McpRoutes.AUTHORIZE).tokenEndpoint(McpRoutes.TOKEN).build();
    }

    @Bean
    public OAuth2AuthorizationService mcpAuthorizations() {
        return new InMemoryOAuth2AuthorizationService();
    }

    @Bean
    public OAuth2TokenCustomizer<OAuth2TokenClaimsContext> mcpTokenAudience(McpProperties properties) {
        return context -> context.getClaims().audience(List.of(properties.resource()));
    }

    @Bean
    public OpaqueTokenIntrospector mcpIntrospector(McpProperties properties, OAuth2AuthorizationService authorizations) {
        return token -> {
            OAuth2Authorization authorization = authorizations.findByToken(token, OAuth2TokenType.ACCESS_TOKEN);
            if (authorization == null || !authorization.getAccessToken().isActive()
                    || authorization.getAccessToken().getClaims() == null
                    || !List.of(properties.resource()).equals(authorization.getAccessToken().getClaims().get("aud"))
                    || !authorization.getAccessToken().getToken().getScopes().contains(READ_SCOPE)) {
                throw new BadOpaqueTokenException("Invalid MCP access token");
            }
            return new DefaultOAuth2AuthenticatedPrincipal(authorization.getPrincipalName(),
                    authorization.getAccessToken().getClaims(), List.of(READ));
        };
    }

    @Bean
    @Order(1)
    public SecurityFilterChain mcpAuthorizationServer(HttpSecurity http, McpProperties properties,
                                                      McpLoginRequests logins, RegisteredClientRepository clients) throws Exception {
        OAuth2AuthorizationServerConfigurer server = new OAuth2AuthorizationServerConfigurer();
        return http.securityMatcher(server.getEndpointsMatcher())
                .with(server, config -> config.authorizationServerMetadataEndpoint(metadata -> metadata
                        .authorizationServerMetadataCustomizer(builder -> builder.scope(READ_SCOPE)
                                .grantTypes(types -> {
                                    types.clear();
                                    types.add(AuthorizationGrantType.AUTHORIZATION_CODE.getValue());
                                })
                                .tokenEndpointAuthenticationMethods(methods -> {
                                    methods.clear();
                                    methods.add(ClientAuthenticationMethod.NONE.getValue());
                                })
                                .claim("resource_indicators_supported", true))))
                .authorizeHttpRequests(requests -> requests.anyRequest().permitAll())
                .securityContext(context -> context.securityContextRepository(new NullSecurityContextRepository()))
                .requestCache(AbstractHttpConfigurer::disable)
                // Supply the browser's one-time identity before Spring validates the authorization request.
                .addFilterAfter(new McpAuthorizationFilter(properties, logins, clients), SecurityContextHolderFilter.class)
                .build();
    }

    @Bean
    @Order(2)
    public SecurityFilterChain mcpResource(HttpSecurity http) throws Exception {
        BearerTokenAuthenticationEntryPoint bearer = new BearerTokenAuthenticationEntryPoint();
        return http.securityMatcher(McpRoutes.MCP)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(AbstractHttpConfigurer::disable)
                .csrf(AbstractHttpConfigurer::disable)
                .authorizeHttpRequests(requests -> requests.anyRequest().hasAuthority(READ.getAuthority()))
                .oauth2ResourceServer(resource -> resource.opaqueToken(opaque -> {})
                        .authenticationEntryPoint((request, response, error) -> {
                            bearer.commence(request, response, error);
                            String challenge = response.getHeader(HttpHeaders.WWW_AUTHENTICATE);
                            response.setHeader(HttpHeaders.WWW_AUTHENTICATE, challenge + ", scope=\"" + READ_SCOPE + "\"");
                        }))
                .build();
    }

    @Bean
    @Order(3)
    public SecurityFilterChain mcpBrowser(HttpSecurity http) throws Exception {
        return http.authorizeHttpRequests(requests -> requests
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.GET, McpRoutes.LOGIN, McpRoutes.LOGIN_STATE,
                                McpRoutes.COMPLETE_LOGIN_SCRIPT, McpRoutes.RESOURCE_METADATA,
                                McpRoutes.RESOURCE_METADATA_ROOT).permitAll()
                        .requestMatchers(HttpMethod.POST, McpRoutes.COMPLETE_LOGIN, McpRoutes.SEND_LOGIN).permitAll()
                        .anyRequest().denyAll())
                .exceptionHandling(errors -> errors.authenticationEntryPoint((request, response, error) ->
                        response.setStatus(HttpServletResponse.SC_FORBIDDEN)))
                .requestCache(AbstractHttpConfigurer::disable)
                .build();
    }
}
