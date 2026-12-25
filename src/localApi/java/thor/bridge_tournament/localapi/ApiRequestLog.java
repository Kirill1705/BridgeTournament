package thor.bridge_tournament.localapi;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;
import thor.bridge_tournament.core.service.access.OperationLogContext;
import thor.bridge_tournament.localapi.security.LocalApiSecurity.LocalPrincipal;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Component
public class ApiRequestLog extends OncePerRequestFilter {
    private static final Logger LOG = LoggerFactory.getLogger(ApiRequestLog.class);

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String operationId = UUID.randomUUID().toString();
        UUID actor = request.getUserPrincipal() instanceof Authentication authentication
                && authentication.getPrincipal() instanceof LocalPrincipal principal ? principal.getUserId() : null;
        long start = System.nanoTime();
        response.setHeader("X-Operation-Id", operationId);
        try (OperationLogContext.Scope scope = OperationLogContext.open(LocalApiApplication.PROFILE, operationId)) {
            LOG.info("rest_request_started operation_id={} actor_id={} method={}", operationId, actor, request.getMethod());
            try {
                chain.doFilter(request, response);
            } finally {
                LOG.info("rest_request_finished operation_id={} actor_id={} method={} route={} status={} elapsed_ms={}",
                        operationId, actor, request.getMethod(), request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE),
                        response.getStatus(), TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
            }
        }
    }
}
