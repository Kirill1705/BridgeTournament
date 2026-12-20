package thor.bridge_tournament.localapi;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import thor.bridge_tournament.core.exception.BoardAnalysisException;
import thor.bridge_tournament.core.exception.ResourceNotFoundException;
import thor.bridge_tournament.core.port.dto.board.BoardAnalysisOutcome;
import thor.bridge_tournament.core.port.input.BoardMinimaxService;
import thor.bridge_tournament.core.service.access.OperationLogContext;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@Component
public class MinimaxJobs {
    private static final Logger LOG = LoggerFactory.getLogger(MinimaxJobs.class);
    private static final int CAPACITY = 128;
    private static final Duration LIFETIME = Duration.ofHours(1);
    private final Map<UUID, Job> jobs = new LinkedHashMap<>();
    private final BoardMinimaxService minimax;

    public MinimaxJobs(BoardMinimaxService minimax) {
        this.minimax = minimax;
    }

    public Status calculate(UUID actor, UUID tournamentId, int board) {
        Status status = create(actor);
        LOG.info("rest_minimax_requested operation_id={} job_id={} actor_id={} tournament_id={} board={} by_id={}",
                MDC.get(OperationLogContext.ID), status.jobId(), actor, tournamentId, board, tournamentId == null);
        try {
            if (tournamentId == null) minimax.calculate(actor, board, status.jobId());
            else minimax.calculate(actor, tournamentId, board, status.jobId());
            return status;
        } catch (RuntimeException error) {
            synchronized (jobs) {
                jobs.remove(status.jobId());
            }
            throw error;
        }
    }

    private Status create(UUID actor) {
        Instant now = Instant.now();
        synchronized (jobs) {
            jobs.values().removeIf(job -> !job.expiresAt().isAfter(now));
            if (jobs.size() >= CAPACITY) {
                UUID completed = jobs.values().stream().map(Job::status).filter(status -> status.state() != State.PENDING)
                        .map(Status::jobId).findFirst().orElseThrow(() -> new BoardAnalysisException("Очередь расчётов заполнена."));
                jobs.remove(completed);
            }
            Status status = new Status(UUID.randomUUID(), State.PENDING, null);
            jobs.put(status.jobId(), new Job(actor, now.plus(LIFETIME), status));
            return status;
        }
    }

    @EventListener
    public void completed(BoardAnalysisOutcome outcome) {
        synchronized (jobs) {
            jobs.computeIfPresent(outcome.jobId(), (id, job) -> {
                State state = outcome.failure() == null ? State.COMPLETED : State.FAILED;
                LOG.info("rest_minimax_finished job_id={} actor_id={} state={}", id, job.actor(), state);
                return new Job(job.actor(), job.expiresAt(), new Status(id, state, outcome.failure()));
            });
        }
    }

    public Status get(UUID actor, UUID jobId) {
        synchronized (jobs) {
            Job job = jobs.get(jobId);
            if (job == null || !job.actor().equals(actor) || !job.expiresAt().isAfter(Instant.now())) {
                throw new ResourceNotFoundException("Запрос на расчёт минимакса не найден.");
            }
            return job.status();
        }
    }

    private record Job(UUID actor, Instant expiresAt, Status status) {}

    public enum State { PENDING, COMPLETED, FAILED }

    public record Status(UUID jobId, State state, String failure) {}
}
