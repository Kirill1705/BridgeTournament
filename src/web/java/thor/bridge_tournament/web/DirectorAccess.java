package thor.bridge_tournament.web;

import jakarta.servlet.http.HttpServletRequest;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import thor.bridge_tournament.core.domain.CurrentTournamentManager.PairRegistration;
import thor.bridge_tournament.core.service.access.TournamentOperationsAccess;

import java.util.UUID;

/** Resolve the web tab's tournament independently of Telegram's persistent selection. */
@Aspect
@Component
public class DirectorAccess {
    private static final Logger LOG = LoggerFactory.getLogger(DirectorAccess.class);
    public static final String HEADER = "X-Tournament-Id";
    private static final String RECOGNIZE = "recognize";
    private static final String MINIMAX = "minimax";
    private static final String OPENING_LEADS = "openingLeads";
    private final WebRateLimits limits;
    private final HttpServletRequest request;
    private final TournamentOperationsAccess access;

    public DirectorAccess(HttpServletRequest request, TournamentOperationsAccess access, WebRateLimits limits) {
        this.limits = limits;
        this.request = request;
        this.access = access;
    }

    @Around("execution(public * thor.bridge_tournament.localapi.*Controller.*(..)) || " +
            "execution(public * thor.bridge_tournament.web.DirectorDeskController.*(..)) || " +
            "execution(public * thor.bridge_tournament.web.DirectorMovementController.*(..))")
    public Object scoped(ProceedingJoinPoint action) {
        if (!(SecurityContextHolder.getContext().getAuthentication().getPrincipal()
                instanceof DeviceAuthentication.Principal principal)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        UUID actor = principal.userId();
        String header = request.getHeader(HEADER);
        if (header == null || !header.matches("[a-fA-F0-9]{8}(-[a-fA-F0-9]{4}){3}-[a-fA-F0-9]{12}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Выберите турнир.");
        }
        UUID id = UUID.fromString(header);
        LOG.info("web_director_action actor_id={} tournament_id={} action={}", actor, id, action.getSignature().toShortString());
        // These services check an explicit tournament ID. Keep remote calls and DDS dispatch outside the wrapper transaction.
        String method = action.getSignature().getName();
        boolean post = "POST".equals(request.getMethod());
        if (post && RECOGNIZE.equals(method)) limits.check(WebRateLimits.Action.RECOGNITION, actor.toString());
        boolean dds = MINIMAX.equals(method) || OPENING_LEADS.equals(method);
        if (post && dds) limits.check(WebRateLimits.Action.MINIMAX, actor.toString());
        boolean forUpdate = !"GET".equals(request.getMethod()) && !RECOGNIZE.equals(method) && !dds;
        return access.asDirector(actor, id, forUpdate, PairRegistration.SELECT_FOR_TELEGRAM_PLAYERS, () -> invoke(action));
    }

    private static Object invoke(ProceedingJoinPoint action) {
        try {
            return action.proceed();
        } catch (RuntimeException | Error error) {
            throw error;
        } catch (Throwable error) {
            throw new IllegalStateException(error);
        }
    }
}
