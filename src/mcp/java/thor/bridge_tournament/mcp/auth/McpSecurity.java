package thor.bridge_tournament.mcp.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.annotation.web.configurers.oauth2.server.authorization.OAuth2AuthorizationServerConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.DefaultOAuth2AuthenticatedPrincipal;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AccessTokenAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.client.InMemoryRegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.settings.AuthorizationServerSettings;
import org.springframework.security.oauth2.server.authorization.settings.ClientSettings;
import org.springframework.security.oauth2.server.authorization.settings.OAuth2TokenFormat;
import org.springframework.security.oauth2.server.authorization.settings.TokenSettings;
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenClaimNames;
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenClaimsContext;
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenCustomizer;
import org.springframework.security.oauth2.server.resource.introspection.BadOpaqueTokenException;
import org.springframework.security.oauth2.server.resource.introspection.OpaqueTokenIntrospector;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.NullSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import thor.bridge_tournament.mcp.McpApplication;
import thor.bridge_tournament.mcp.McpProperties;
import thor.bridge_tournament.mcp.McpRoutes;

import java.io.IOException;
import java.util.List;
import java.util.Map;

@Configuration(proxyBeanMethods = false)
@Profile(McpApplication.PROFILE)
@EnableConfigurationProperties(McpProperties.class)
public class McpSecurity {
    public static final String READ_SCOPE = "bridge:read";
    public static final String WRITE_SCOPE = "bridge:write";
    public static final String PENDING_USERNAME = "telegram_username";
    private static final SimpleGrantedAuthority READ = new SimpleGrantedAuthority("SCOPE_" + READ_SCOPE);
    public static final SimpleGrantedAuthority WRITE = new SimpleGrantedAuthority("SCOPE_" + WRITE_SCOPE);
    private static final ObjectMapper JSON = new ObjectMapper();

    @Bean
    public RegisteredClientRepository mcpClients(McpProperties properties) {
        RegisteredClient client = RegisteredClient.withId(properties.clientId())
                .clientId(properties.clientId())
                .clientName(properties.clientName())
                .clientAuthenticationMethod(ClientAuthenticationMethod.NONE)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUris(uris -> properties.redirectUris().forEach(uri -> uris.add(uri.toASCIIString())))
                .scope(READ_SCOPE)
                .scope(WRITE_SCOPE)
                .clientSettings(ClientSettings.builder().requireProofKey(true).requireAuthorizationConsent(false).build())
                .tokenSettings(TokenSettings.builder()
                        .accessTokenFormat(OAuth2TokenFormat.REFERENCE)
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
    public OAuth2AuthorizationService mcpAuthorizations(JdbcClient jdbc, RegisteredClientRepository clients) {
        return new McpAuthorizations(jdbc, clients);
    }

    @Bean
    public OAuth2TokenCustomizer<OAuth2TokenClaimsContext> mcpTokenAudience(McpProperties properties) {
        return context -> {
            context.getClaims().audience(List.of(properties.resource()))
                    .claims(claims -> claims.remove(OAuth2TokenClaimNames.EXP));
            if (context.getPrincipal().getPrincipal() instanceof McpPendingProfile profile && profile.username() != null) {
                context.getClaims().claim(PENDING_USERNAME, profile.username());
            }
        };
    }

    @Bean
    public OpaqueTokenIntrospector mcpIntrospector(McpProperties properties, OAuth2AuthorizationService authorizations) {
        return token -> {
            OAuth2Authorization authorization = authorizations.findByToken(token, OAuth2TokenType.ACCESS_TOKEN);
            if (authorization == null || authorization.getAccessToken() == null || !authorization.getAccessToken().isActive()
                    || authorization.getAccessToken().getClaims() == null
                    || !List.of(properties.resource()).equals(authorization.getAccessToken().getClaims().get("aud"))
                    || !authorization.getAccessToken().getToken().getScopes().contains(READ_SCOPE)) {
                throw new BadOpaqueTokenException("Invalid MCP access token");
            }
            boolean writable = authorization.getAccessToken().getToken().getScopes().contains(WRITE_SCOPE);
            return new DefaultOAuth2AuthenticatedPrincipal(authorization.getPrincipalName(),
                    authorization.getAccessToken().getClaims(), writable ? List.of(READ, WRITE) : List.of(READ));
        };
    }

    @Bean
    @Order(1)
    public SecurityFilterChain mcpAuthorizationServer(HttpSecurity http, McpProperties properties,
                                                      McpLoginRequests logins, RegisteredClientRepository clients) throws Exception {
        OAuth2AuthorizationServerConfigurer server = new OAuth2AuthorizationServerConfigurer();
        return http.securityMatcher(server.getEndpointsMatcher())
                .with(server, config -> config.tokenEndpoint(endpoint -> endpoint.accessTokenResponseHandler(
                                (request, response, authentication) -> writeAccessToken(response, authentication)))
                        .authorizationServerMetadataEndpoint(metadata -> metadata
                        .authorizationServerMetadataCustomizer(builder -> builder.scope(READ_SCOPE).scope(WRITE_SCOPE)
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

    private static void writeAccessToken(HttpServletResponse response, Authentication authentication) throws IOException {
        OAuth2AccessToken token = ((OAuth2AccessTokenAuthenticationToken) authentication).getAccessToken();
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.setHeader(HttpHeaders.PRAGMA, "no-cache");
        JSON.writeValue(response.getOutputStream(), Map.of(
                OAuth2ParameterNames.ACCESS_TOKEN, token.getTokenValue(),
                OAuth2ParameterNames.TOKEN_TYPE, token.getTokenType().getValue(),
                OAuth2ParameterNames.SCOPE, String.join(" ", token.getScopes())));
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
