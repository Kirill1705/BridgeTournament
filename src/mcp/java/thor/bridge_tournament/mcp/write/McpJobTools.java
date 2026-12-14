package thor.bridge_tournament.mcp.write;

import io.modelcontextprotocol.server.McpStatelessServerFeatures.SyncToolSpecification;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import thor.bridge_tournament.core.domain.board.Direction;
import thor.bridge_tournament.core.port.dto.board.BoardAnalysisOutcome;
import thor.bridge_tournament.core.port.input.BoardDealService;
import thor.bridge_tournament.core.port.input.BoardMinimaxService;
import thor.bridge_tournament.core.port.output.TransactionalManager;
import thor.bridge_tournament.core.service.access.TournamentOperationsQueries;
import thor.bridge_tournament.core.service.access.TournamentOperationsQueries.BoardReference;
import thor.bridge_tournament.mcp.McpApplication;
import thor.bridge_tournament.mcp.McpExtendedCatalog;
import thor.bridge_tournament.mcp.McpToolCatalog.Parameters;
import thor.bridge_tournament.mcp.McpToolCatalog.ToolError;
import thor.bridge_tournament.mcp.McpToolLog;
import thor.bridge_tournament.presentation.telegram.HandPhotos;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import static thor.bridge_tournament.mcp.McpQueryTools.*;
import static thor.bridge_tournament.mcp.McpToolCatalog.*;

@Component
@Profile(McpApplication.PROFILE)
public class McpJobTools implements McpMutationSource, McpExtendedCatalog {
    private static final Logger LOG = LoggerFactory.getLogger(McpJobTools.class);
    private static final Duration LIFETIME = Duration.ofHours(1);
    private static final int CAPACITY = 128;
    private final Map<UUID, Job> jobs = new HashMap<>();
    private final ThreadPoolExecutor photos = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(8), Thread.ofPlatform().daemon().name("mcp-photo-").factory());
    private final BoardMinimaxService minimax;
    private final BoardDealService deals;
    private final HandPhotos recognition;
    private final McpUploads uploads;
    private final TransactionalManager transactions;
    private final TournamentOperationsQueries queries;
    private final boolean minimaxDisabled;

    public McpJobTools(BoardMinimaxService minimax, BoardDealService deals, HandPhotos recognition, McpUploads uploads,
                       TransactionalManager transactions, TournamentOperationsQueries queries,
                       @Value("${bridge.double-dummy.disabled:false}") boolean minimaxDisabled) {
        this.minimax = minimax;
        this.deals = deals;
        this.recognition = recognition;
        this.uploads = uploads;
        this.transactions = transactions;
        this.queries = queries;
        this.minimaxDisabled = minimaxDisabled;
    }

    @Override
    public List<SyncToolSpecification> tools() {
        return List.of(read("get_job_status", "Состояние своего запроса на минимакс или распознавание фото.",
                (actor, args) -> get(actor, args.id("job_id")), uuid("job_id", true)));
    }

    @Override
    public List<Action> actions() {
        return List.of(
                new Action("upload_tournament_file", "Временно загрузить PBN, JPEG или PNG для обработки.",
                        null, null, null, (actor, args, detail) -> Map.of("upload_id",
                        uploads.add(actor, args.text("media_type"), args.text("content_base64"))),
                        List.of(choice("media_type", true, McpUploads.PBN, McpUploads.JPEG, McpUploads.PNG),
                                required("content_base64", "string"))),
                McpBoardChanges.boardAction("request_minimax", "Поставить расчёт полного расклада в очередь.",
                        null, this::requestMinimax, BOARD_REF),
                McpBoardChanges.boardAction("recognize_hand_photo", "Распознать руку на загруженном фото.",
                        null, this::recognize, BOARD_REF, choice("direction", true, "N", "E", "S", "W"), uuid("upload_id", true)));
    }

    private Object requestMinimax(UUID actor, Parameters args, Object detail) {
        if (minimaxDisabled) throw new ToolError("MINIMAX_UNAVAILABLE", "Расчёт минимакса отключён.");
        BoardReference ref = boardRef(args);
        queries.protocol(actor, ref);
        Job job = create(actor, "minimax");
        try {
            if (ref.boardId() == null) minimax.calculate(actor, ref.tournamentId(), ref.boardNumber(), job.id());
            else minimax.calculate(actor, ref.boardId(), job.id());
        } catch (RuntimeException error) {
            remove(job.id());
            throw error;
        }
        return view(job);
    }

    private Object recognize(UUID actor, Parameters args, Object detail) {
        BoardReference ref = boardRef(args);
        Direction direction = Direction.valueOf(args.text("direction"));
        if (ref.boardId() == null) deals.getHandForEntry(actor, ref.tournamentId(), ref.boardNumber(), direction);
        else deals.getHandForEntry(actor, ref.boardId(), direction);
        McpUploads.Upload upload = uploads.get(actor, args.id("upload_id"));
        if (!McpUploads.JPEG.equals(upload.type()) && !McpUploads.PNG.equals(upload.type())) {
            throw new ToolError("INVALID_FILE", "Выберите загруженное фото JPEG или PNG.");
        }
        Job job = create(actor, "recognize_hand_photo");
        transactions.afterCommit(() -> enqueuePhoto(job.id(), direction, upload.bytes()));
        return view(job);
    }

    private void enqueuePhoto(UUID id, Direction direction, byte[] bytes) {
        try {
            photos.execute(() -> {
                try {
                    finish(id, Status.RUNNING, null);
                    HandPhotos.RecognitionResult answer = recognition.recognizeUpload(id, bytes);
                    if (answer instanceof HandPhotos.Recognition recognized) {
                        finish(id, Status.COMPLETED, Map.of("direction", direction, "hand_pbn", recognized.hand().toPbn()));
                    } else if (answer instanceof HandPhotos.RejectedRecognition rejected) {
                        finish(id, Status.FAILED, Map.of("message", "На фото не распознана полная рука.",
                                "recognized_cards", rejected.recognizedCardCount().orElse(0)));
                    }
                } catch (RuntimeException error) {
                    LOG.warn("mcp_photo_job_failed job_id={} error_type={}", id, error.getClass().getSimpleName());
                    finish(id, Status.FAILED, Map.of("message", "Распознавание фото сейчас недоступно."));
                }
            });
        } catch (RejectedExecutionException error) {
            finish(id, Status.FAILED, Map.of("message", "Очередь распознавания занята."));
        }
    }

    @EventListener
    public void analysisFinished(BoardAnalysisOutcome outcome) {
        if (outcome.failure() != null) finish(outcome.jobId(), Status.FAILED, Map.of("message", outcome.failure()));
        else finish(outcome.jobId(), Status.COMPLETED, Map.of("saved", true));
    }

    private synchronized Job create(UUID actor, String operation) {
        Instant now = Instant.now();
        jobs.values().removeIf(job -> !job.expiresAt().isAfter(now));
        if (jobs.size() >= CAPACITY) throw new ToolError("JOBS_BUSY", "Хранилище заданий занято. Повторите позже.");
        UUID id = UUID.randomUUID();
        Job job = new Job(id, actor, operation, now.plus(LIFETIME), Status.QUEUED, null);
        jobs.put(id, job);
        LOG.info("mcp_job_status call_id={} job_id={} actor_id={} operation={} status={}",
                MDC.get(McpToolLog.CALL_ID), id, actor, operation, job.status());
        return job;
    }

    private synchronized void finish(UUID id, Status status, Object result) {
        jobs.computeIfPresent(id, (key, previous) -> {
            LOG.info("mcp_job_status job_id={} actor_id={} operation={} previous={} status={}",
                    key, previous.actor(), previous.operation(), previous.status(), status);
            return new Job(key, previous.actor(), previous.operation(), previous.expiresAt(), status, result);
        });
    }

    private synchronized void remove(UUID id) {
        jobs.remove(id);
    }

    private synchronized View get(UUID actor, UUID id) {
        Job job = jobs.get(id);
        if (job == null || !job.actor().equals(actor) || !job.expiresAt().isAfter(Instant.now())) {
            throw new ToolError("JOB_UNAVAILABLE", "Задание недоступно или истекло.");
        }
        return view(job);
    }

    private static View view(Job job) {
        return new View(job.id(), job.operation(), job.status(), job.result());
    }

    @PreDestroy
    public void close() {
        photos.shutdownNow();
    }

    private record Job(UUID id, UUID actor, String operation, Instant expiresAt, Status status, Object result) {}
    public record View(UUID job_id, String operation, Status status, Object result) {}
    public enum Status { QUEUED, RUNNING, COMPLETED, FAILED }
}
