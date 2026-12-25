package thor.bridge_tournament.infrastructure.dds;

import lombok.extern.slf4j.Slf4j;
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.board.DealDto;
import thor.bridge_tournament.core.port.dto.board.DoubleDummyDto;
import thor.bridge_tournament.core.port.dto.board.BoardAnalysisRequestDto;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.board.OpeningLeadsDto;
import thor.bridge_tournament.core.port.input.BoardAnalysisService;
import thor.bridge_tournament.core.port.output.BoardAnalysisCalculator;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.ObjLongConsumer;

@Slf4j
public class AsyncBoardAnalysisCalculator implements BoardAnalysisCalculator, AutoCloseable {
    private static final Duration LEAD_TIMEOUT = Duration.ofSeconds(5);
    private final DoubleDummySolver solver;
    private final BoardAnalysisService results;
    private final Duration timeout;
    private final ThreadPoolExecutor worker;
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon(true).name("dds-timeout").factory());
    private final ExecutorService callbacks = Executors.newVirtualThreadPerTaskExecutor();
    private final ConcurrentMap<CalculationKey, Calculation> pending = new ConcurrentHashMap<>();
    private volatile ObjLongConsumer<String> completion = (outcome, nanos) -> {};

    public int queued() {
        return worker.getQueue().size();
    }

    public void onCompletion(ObjLongConsumer<String> observer) {
        completion = observer;
    }

    public AsyncBoardAnalysisCalculator(DoubleDummySolver solver, BoardAnalysisService results, Duration timeout, int queueCapacity) {
        if (timeout.isZero() || timeout.isNegative()) throw new IllegalArgumentException("DDS timeout must be positive");
        this.solver = solver;
        this.results = results;
        this.timeout = timeout;
        this.worker = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(queueCapacity),
                Thread.ofPlatform().daemon(true).name("dds-worker").factory());
    }

    @Override
    public void request(BoardAnalysisRequestDto request) {
        BoardDto board = request.board();
        var key = new CalculationKey(request.tournamentId(), board.id(), board.deal(), request.requestedBy(), request.jobId());
        var calculation = new Calculation(key, request);
        if (pending.putIfAbsent(key, calculation) != null) return;
        try {
            calculation.deadline = timer.schedule(() -> {
                worker.remove(calculation);
                calculation.fail("Ответ не получен за " + timeout.toMillis() / 1000d + " с.", null);
            }, timeout.toNanos(), TimeUnit.NANOSECONDS);
            worker.execute(calculation);
        } catch (RejectedExecutionException error) {
            calculation.fail("Очередь расчётов недоступна или переполнена.", error);
        }
    }

    @Override
    public CompletableFuture<OpeningLeadsDto> openingLeads(BoardEntryDto entry) {
        long start = System.nanoTime();
        long budget = LEAD_TIMEOUT.toNanos();
        var result = new CompletableFuture<OpeningLeadsDto>();
        Runnable task = () -> {
            if (result.isDone()) return;
            long queued = System.nanoTime() - start;
            if (queued >= budget) {
                result.completeExceptionally(new TimeoutException());
                return;
            }
            log.info("dds_leads_started board_id={} entry_id={} revision={} contract={} declarer={} queue_ms={}",
                    entry.board().id(), entry.id(), entry.revision(), entry.contract(), entry.declarer(),
                    TimeUnit.NANOSECONDS.toMillis(queued));
            try {
                OpeningLeadsDto leads = solver.openingLeads(entry);
                if (System.nanoTime() - start >= budget) result.completeExceptionally(new TimeoutException());
                if (!result.complete(leads)) log.info("dds_leads_late entry_id={} revision={}", entry.id(), entry.revision());
            } catch (RuntimeException | LinkageError error) {
                result.completeExceptionally(error);
            }
        };
        result.whenComplete((leads, error) -> {
            if (error != null) worker.remove(task);
            long elapsed = System.nanoTime() - start;
            String outcome = error == null ? "success" : error instanceof TimeoutException ? "timeout"
                    : error instanceof RejectedExecutionException ? "full" : "error";
            completion.accept(outcome, elapsed);
            log.info("dds_leads_finished board_id={} entry_id={} revision={} outcome={} elapsed_ms={}",
                    entry.board().id(), entry.id(), entry.revision(), outcome, TimeUnit.NANOSECONDS.toMillis(elapsed));
            if ("error".equals(outcome)) log.warn("dds_leads_failed entry_id={}", entry.id(), error);
        });
        result.orTimeout(budget, TimeUnit.NANOSECONDS);
        try {
            worker.execute(task);
        } catch (RejectedExecutionException error) {
            result.completeExceptionally(error);
        }
        return result;
    }

    @Override
    public void close() {
        pending.values().forEach(calculation -> calculation.finished.set(true));
        pending.clear();
        timer.shutdownNow();
        worker.shutdownNow();
        callbacks.shutdownNow();
    }

    private void dispatch(Runnable action) {
        try {
            callbacks.execute(action);
        } catch (RejectedExecutionException error) {
            log.warn("Не удалось обработать результат DDS при завершении приложения", error);
        }
    }

    private record CalculationKey(UUID tournamentId, int boardId, DealDto deal, UUID requestedBy, UUID jobId) {}

    private final class Calculation implements Runnable {
        private final CalculationKey key;
        private final BoardAnalysisRequestDto request;
        private final BoardDto board;
        private final long requestedAt = System.nanoTime();
        private final AtomicBoolean finished = new AtomicBoolean();
        private volatile long startedAt;
        private volatile ScheduledFuture<?> deadline;

        private Calculation(CalculationKey key, BoardAnalysisRequestDto request) {
            this.key = key;
            this.request = request;
            this.board = request.board();
        }

        @Override
        public void run() {
            if (finished.get()) return;
            startedAt = System.nanoTime();
            log.info("Начат расчёт DDS: tournament_id={} board_id={} board_number={} requested_by={} queue_ms={}",
                    key.tournamentId(), board.id(), board.number(), key.requestedBy(),
                    TimeUnit.NANOSECONDS.toMillis(startedAt - requestedAt));
            try {
                DoubleDummyDto analysis = solver.calculate(board.deal());
                boolean accepted = finish("success");
                log.info("Завершён расчёт DDS: tournament_id={} board_id={} board_number={} calculation_ms={} accepted={}",
                        key.tournamentId(), board.id(), board.number(), TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt), accepted);
                if (accepted) dispatch(() -> {
                    try {
                        results.save(request, analysis);
                    } catch (RuntimeException error) {
                        log.error("Не удалось сохранить результат DDS: tournament_id={} board_id={}", key.tournamentId(), board.id(), error);
                        report("Получен некорректный результат или не удалось его сохранить.");
                    }
                });
            } catch (RuntimeException | LinkageError error) {
                fail("DDS недоступен или завершился с ошибкой.", error);
            }
        }

        private boolean finish(String outcome) {
            if (!finished.compareAndSet(false, true)) return false;
            if (deadline != null) deadline.cancel(false);
            pending.remove(key, this);
            completion.accept(outcome, System.nanoTime() - requestedAt);
            return true;
        }

        private void fail(String reason, Throwable error) {
            if (!finish(error == null ? "timeout" : error instanceof RejectedExecutionException ? "full" : "error")) return;
            log.warn("Ошибка DDS: tournament_id={} board_id={} board_number={} started={} total_ms={} reason={}",
                    key.tournamentId(), board.id(), board.number(), startedAt != 0,
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - requestedAt), reason, error);
            dispatch(() -> report(reason));
        }

        private void report(String reason) {
            try {
                results.reportFailure(request, reason);
            } catch (RuntimeException error) {
                log.error("Не удалось отправить уведомление об ошибке DDS: tournament_id={} board_id={}", key.tournamentId(), board.id(), error);
            }
        }
    }
}
