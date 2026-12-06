package thor.bridge_tournament.mcp.auth;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.util.UriUtils;
import thor.bridge_tournament.mcp.McpProperties;
import thor.bridge_tournament.mcp.McpRoutes;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

public final class McpAuthorizationFilter extends OncePerRequestFilter {
    private static final Pattern PKCE = Pattern.compile("[A-Za-z0-9_-]{43}");
    private static final String RESOURCE = "resource";
    private static final String LOGIN_HINT = "login_hint";
    private static final String CODE_CHALLENGE = "code_challenge";
    private static final String CODE_CHALLENGE_METHOD = "code_challenge_method";

    private final McpProperties properties;
    private final McpLoginRequests logins;
    private final RegisteredClientRepository clients;

    public McpAuthorizationFilter(McpProperties properties, McpLoginRequests logins, RegisteredClientRepository clients) {
        this.properties = properties;
        this.logins = logins;
        this.clients = clients;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getServletPath();
        if (McpRoutes.TOKEN.equals(path) && !validResource(request)) {
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write("{\"error\":\"invalid_target\"}");
            return;
        }
        if (!McpRoutes.AUTHORIZE.equals(path)) {
            chain.doFilter(request, response);
            return;
        }
        if (!"GET".equals(request.getMethod())) {
            response.setStatus(HttpServletResponse.SC_METHOD_NOT_ALLOWED);
            response.setHeader(HttpHeaders.ALLOW, "GET");
            return;
        }
        String clientId = request.getParameter(OAuth2ParameterNames.CLIENT_ID);
        String redirectUri = request.getParameter(OAuth2ParameterNames.REDIRECT_URI);
        String state = request.getParameter(OAuth2ParameterNames.STATE);
        RegisteredClient client = clientId == null ? null : clients.findByClientId(clientId);
        if (client == null || redirectUri == null || !client.getRedirectUris().contains(redirectUri)
                || request.getParameterMap().values().stream().anyMatch(values -> values.length != 1)
                || state == null || state.isBlank() || state.length() > 512) {
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
            return;
        }
        if (!validResource(request)) {
            redirect(response, errorRedirect(redirectUri, state, "invalid_target"));
            return;
        }
        String challenge = request.getParameter(CODE_CHALLENGE);
        if (!"code".equals(request.getParameter(OAuth2ParameterNames.RESPONSE_TYPE))
                || !"S256".equals(request.getParameter(CODE_CHALLENGE_METHOD))
                || challenge == null || !PKCE.matcher(challenge).matches()
                || request.getParameter("request") != null || request.getParameter("request_uri") != null
                || request.getParameter("response_mode") != null) {
            redirect(response, errorRedirect(redirectUri, state, "invalid_request"));
            return;
        }
        String scope = request.getParameter(OAuth2ParameterNames.SCOPE);
        if (scope == null) {
            redirect(response, McpRoutes.AUTHORIZE + "?" + request.getQueryString()
                    + "&scope=" + encode(McpSecurity.READ_SCOPE));
            return;
        }
        boolean writable = scope.equals(McpSecurity.READ_SCOPE + " " + McpSecurity.WRITE_SCOPE)
                || scope.equals(McpSecurity.WRITE_SCOPE + " " + McpSecurity.READ_SCOPE);
        if (!McpSecurity.READ_SCOPE.equals(scope) && !writable) {
            redirect(response, errorRedirect(redirectUri, state, "invalid_scope"));
            return;
        }
        McpLoginRequests.LoginIdentity identity = logins.redeem(request);
        if (identity != null) {
            Object principal = identity.userId() == null ? new McpPendingProfile(identity.telegramId(), identity.username())
                    : identity.userId().toString();
            SecurityContextHolder.getContext().setAuthentication(
                    UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of()));
            chain.doFilter(request, response);
            return;
        }
        if (!logins.start(request, client.getClientName(), redirectUri, state,
                McpTelegramConsentHandler.normalizeHandle(request.getParameter(LOGIN_HINT)), writable)) {
            redirect(response, errorRedirect(redirectUri, state, "temporarily_unavailable"));
            return;
        }
        redirect(response, McpRoutes.LOGIN);
    }

    private boolean validResource(HttpServletRequest request) {
        String[] resources = request.getParameterValues(RESOURCE);
        return resources == null || (resources.length == 1 && properties.resource().equals(resources[0]));
    }

    public static String errorRedirect(String redirectUri, String state, String error) {
        return UriComponentsBuilder.fromUriString(redirectUri)
                .queryParam("error", error)
                .queryParam(OAuth2ParameterNames.STATE, encode(state))
                .build(true).toUriString();
    }

    public static void redirect(HttpServletResponse response, String location) {
        response.setStatus(HttpServletResponse.SC_SEE_OTHER);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.setHeader(HttpHeaders.LOCATION, location);
    }

    private static String encode(String value) {
        return UriUtils.encode(value, StandardCharsets.UTF_8);
    }
}
