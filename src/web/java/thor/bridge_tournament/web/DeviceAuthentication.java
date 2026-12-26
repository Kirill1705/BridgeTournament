package thor.bridge_tournament.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.WebUtils;
import thor.bridge_tournament.core.service.access.OperationLogContext;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

public final class DeviceAuthentication extends OncePerRequestFilter {
    private final WebAccounts accounts;

    public DeviceAuthentication(WebAccounts accounts) {
        this.accounts = accounts;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getServletPath();
        return !path.startsWith("/api/") || path.startsWith(WebConfig.AUTH + "/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Cookie device = WebUtils.getCookie(request, AuthController.DEVICE);
        UUID actor = accounts.authenticatedUser(device == null ? null : device.getValue());
        String operationId = UUID.randomUUID().toString();
        response.setHeader("X-Operation-Id", operationId);
        try (OperationLogContext.Scope scope = OperationLogContext.open("web", operationId)) {
            if (actor != null) {
                SecurityContextHolder.getContext().setAuthentication(
                        UsernamePasswordAuthenticationToken.authenticated(new Principal(actor), null, List.of()));
            }
            WebRequestLog.started(request, operationId, actor);
            chain.doFilter(request, response);
        }
    }

    public record Principal(UUID userId) {}
}
