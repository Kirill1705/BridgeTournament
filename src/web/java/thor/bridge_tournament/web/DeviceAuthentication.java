package thor.bridge_tournament.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.util.WebUtils;
import thor.bridge_tournament.core.service.access.OperationLogContext;

import java.io.IOException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

public final class DeviceAuthentication extends OncePerRequestFilter {
    private static final Logger LOG = LoggerFactory.getLogger(DeviceAuthentication.class);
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
        long start = System.nanoTime();
        try (OperationLogContext.Scope scope = OperationLogContext.open("web", operationId)) {
            if (actor != null) {
                SecurityContextHolder.getContext().setAuthentication(
                        UsernamePasswordAuthenticationToken.authenticated(new Principal(actor), null, List.of()));
            }
            LOG.info("web_request_started operation_id={} actor_id={} method={}", operationId, actor, request.getMethod());
            try {
                chain.doFilter(request, response);
            } finally {
                LOG.info("web_request_finished operation_id={} actor_id={} method={} route={} status={} elapsed_ms={}",
                        operationId, actor, request.getMethod(), request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE),
                        response.getStatus(), TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
            }
        }
    }

    public record Principal(UUID userId) {}
}
