package thor.bridge_tournament.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.security.autoconfigure.web.servlet.SecurityFilterProperties;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

// Spring Security translates access exceptions into HTTP responses outside DeviceAuthentication.
@Component
@Order(SecurityFilterProperties.DEFAULT_FILTER_ORDER - 1)
public final class WebRequestLog extends OncePerRequestFilter {
    private static final Logger LOG = LoggerFactory.getLogger(WebRequestLog.class);
    private static final String TRACE = WebRequestLog.class.getName() + ".trace";
    private static final String UNKNOWN = "UNKNOWN";

    public static void started(HttpServletRequest request, String operationId, UUID actor) {
        request.setAttribute(TRACE, new Trace(operationId, actor, System.nanoTime()));
        LOG.info("web_request_started operation_id={} actor_id={} method={}", operationId, actor, request.getMethod());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        try {
            chain.doFilter(request, response);
        } catch (IOException | ServletException | RuntimeException error) {
            if (request.getAttribute(TRACE) instanceof Trace trace) {
                LOG.warn("web_request_failed operation_id={} actor_id={} error={} elapsed_ms={}",
                        trace.operationId(), trace.actor(), error.getClass().getSimpleName(), trace.elapsed());
            }
            throw error;
        }
        Object route = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        if (request.getAttribute(TRACE) instanceof Trace trace) {
            LOG.info("web_request_finished operation_id={} actor_id={} method={} route={} status={} elapsed_ms={}",
                    trace.operationId(), trace.actor(), request.getMethod(), route == null ? UNKNOWN : route,
                    response.getStatus(), trace.elapsed());
        } else if (route == null && response.getStatus() >= 400) {
            // A rejected request may contain arbitrary text or credentials, even in its path.
            String method = switch (request.getMethod()) {
                case "GET", "POST", "PUT", "DELETE", "PATCH", "HEAD", "OPTIONS" -> request.getMethod();
                default -> UNKNOWN;
            };
            LOG.info("web_request_unmapped method={} area={} status={}", method, area(request.getRequestURI()), response.getStatus());
        }
    }

    private static String area(String path) {
        if (path.startsWith(WebConfig.AUTH + "/")) return "web_auth";
        if (path.startsWith("/api/")) return "api";
        if (path.equals("/mcp")) return "mcp";
        if (path.startsWith("/auth/telegram/")) return "telegram_auth";
        if (path.startsWith("/.well-known/")) return "metadata";
        if (path.startsWith("/assets/") || path.equals("/favicon.ico")) return "static";
        return "other";
    }

    private record Trace(String operationId, UUID actor, long start) {
        private long elapsed() {
            return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        }
    }
}
