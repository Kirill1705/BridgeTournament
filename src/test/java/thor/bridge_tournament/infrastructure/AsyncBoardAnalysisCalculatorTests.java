package thor.bridge_tournament.infrastructure;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.board.OpeningLeadsDto;
import thor.bridge_tournament.core.port.dto.board.BoardAnalysisRequestDto;
import thor.bridge_tournament.core.exception.BoardAnalysisException;
import thor.bridge_tournament.core.port.dto.board.DealDto;
import thor.bridge_tournament.core.port.dto.board.DoubleDummyDto;
import thor.bridge_tournament.core.port.input.BoardAnalysisService;
import thor.bridge_tournament.core.port.output.BoardAnalysisCalculator;
import thor.bridge_tournament.infrastructure.dds.AsyncBoardAnalysisCalculator;
import thor.bridge_tournament.infrastructure.dds.DoubleDummyConfig;
import thor.bridge_tournament.infrastructure.dds.DoubleDummySolver;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

public class AsyncBoardAnalysisCalculatorTests {
    private final UUID tournament = UUID.randomUUID();
    private final BoardDto board = new BoardDto(1, 1, "N", "-", new DealDto(Map.of("N", "AKQJT98765432...")));
    private final DoubleDummyDto analysis = new DoubleDummyDto(Map.of());
    private final BoardAnalysisService results = mock(BoardAnalysisService.class);
    private final DoubleDummySolver solver = mock(DoubleDummySolver.class);

    private BoardAnalysisRequestDto request(BoardDto value) {
        return new BoardAnalysisRequestDto(tournament, value, null);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void requestReturnsBeforeCalculationAndIdenticalPendingRequestsAreCombined(boolean manual) throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(solver.calculate(any())).thenAnswer(_ -> {
            entered.countDown();
            assertTrue(release.await(3, TimeUnit.SECONDS));
            return analysis;
        });
        var requested = new BoardAnalysisRequestDto(tournament, board, manual ? UUID.randomUUID() : null);
        try (var adapter = new AsyncBoardAnalysisCalculator(solver, results, Duration.ofSeconds(3), 2)) {
            adapter.request(requested);
            assertTrue(entered.await(1, TimeUnit.SECONDS));
            adapter.request(requested);
            verifyNoInteractions(results);
            release.countDown();
            verify(results, timeout(2000)).save(requested, analysis);
            verify(solver, times(1)).calculate(board.deal());
            verify(results, never()).reportFailure(any(BoardAnalysisRequestDto.class), any());
        } finally {
            release.countDown();
        }
    }

    @Test
    public void timeoutReportsOnceAndLateNativeAnswerIsNeverSaved() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(solver.calculate(any())).thenAnswer(_ -> {
            entered.countDown();
            assertTrue(release.await(3, TimeUnit.SECONDS));
            return analysis;
        });
        try (var adapter = new AsyncBoardAnalysisCalculator(solver, results, Duration.ofMillis(150), 2)) {
            adapter.request(tournament, board);
            assertTrue(entered.await(1, TimeUnit.SECONDS));
            verify(results, timeout(2000)).reportFailure(eq(request(board)), contains("Ответ не получен"));
            release.countDown();
            var next = new BoardDto(2, 2, "E", "NS", board.deal());
            adapter.request(tournament, next);
            verify(results, timeout(2000)).save(request(next), analysis);
            verify(results, never()).save(eq(request(board)), any());
            verify(results, times(1)).reportFailure(eq(request(board)), any());
        } finally {
            release.countDown();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void runtimeAndNativeLoadingErrorsAreReportedWithoutEscapingToTheCaller(boolean linkageError) {
        if (linkageError) when(solver.calculate(any())).thenThrow(new UnsatisfiedLinkError("Missing native program"));
        else when(solver.calculate(any())).thenThrow(new IllegalStateException("DDS returned an error"));
        try (var adapter = new AsyncBoardAnalysisCalculator(solver, results, Duration.ofSeconds(2), 2)) {
            assertDoesNotThrow(() -> adapter.request(tournament, board));
            verify(results, timeout(2000)).reportFailure(eq(request(board)), contains("DDS недоступен"));
            verify(results, never()).save(any(BoardAnalysisRequestDto.class), any());
        }
    }

    @Test
    public void invalidResultRejectedByTheInputPortAlsoNotifiesDirectors() {
        when(solver.calculate(any())).thenReturn(analysis);
        doThrow(new IllegalArgumentException("Invalid trick counts")).when(results).save(request(board), analysis);
        try (var adapter = new AsyncBoardAnalysisCalculator(solver, results, Duration.ofSeconds(2), 2)) {
            adapter.request(tournament, board);
            verify(results, timeout(2000)).reportFailure(eq(request(board)), contains("некорректный результат"));
        }
    }

    @Test
    public void openingLeadDeadlineIncludesWaitingForTheNativeWorkerAndDiscardsLateAnswers() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var entry = new BoardEntryDto(UUID.randomUUID(), board, null, null, null, "4S", "N", "hA", 0, 0);
        when(solver.openingLeads(entry)).thenAnswer(_ -> {
            entered.countDown();
            release.await(10, TimeUnit.SECONDS);
            return null;
        });
        try (var adapter = new AsyncBoardAnalysisCalculator(solver, results, Duration.ofSeconds(10), 1)) {
            CompletableFuture<OpeningLeadsDto> running = adapter.openingLeads(entry);
            assertTrue(entered.await(1, TimeUnit.SECONDS));
            CompletableFuture<OpeningLeadsDto> queued = adapter.openingLeads(entry);
            assertTrue(adapter.openingLeads(entry).isCompletedExceptionally());
            assertInstanceOf(TimeoutException.class, assertThrows(CompletionException.class, running::join).getCause());
            assertInstanceOf(TimeoutException.class, assertThrows(CompletionException.class, queued::join).getCause());
            release.countDown();
            verify(solver, times(1)).openingLeads(any());
            verifyNoInteractions(results);
        } finally {
            release.countDown();
        }
    }

    @Test
    public void fullQueueFailsAsynchronouslyAndExpiredQueuedWorkIsSkipped() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(solver.calculate(any())).thenAnswer(_ -> {
            entered.countDown();
            release.await(3, TimeUnit.SECONDS);
            return analysis;
        });
        var second = new BoardDto(2, 2, "E", "NS", board.deal());
        var third = new BoardDto(3, 3, "S", "EW", board.deal());
        try (var adapter = new AsyncBoardAnalysisCalculator(solver, results, Duration.ofMillis(200), 1)) {
            adapter.request(tournament, board);
            assertTrue(entered.await(1, TimeUnit.SECONDS));
            adapter.request(tournament, second);
            adapter.request(tournament, third);
            verify(results, timeout(2000)).reportFailure(eq(request(third)), contains("переполнена"));
            verify(results, timeout(2000)).reportFailure(eq(request(second)), contains("Ответ не получен"));
            verify(results, timeout(2000)).reportFailure(eq(request(board)), contains("Ответ не получен"));
            verify(solver, times(1)).calculate(any());
        } finally {
            release.countDown();
        }
    }

    @Test
    public void disabledPropertySelectsANoOpWithoutCallingTheResultPortAndDefaultSelectsRealAdapter() {
        var context = new ApplicationContextRunner().withUserConfiguration(DoubleDummyConfig.class)
                .withBean(BoardAnalysisService.class, () -> results);
        context.withPropertyValues("bridge.double-dummy.disabled=true").run(application -> {
            assertNull(application.getStartupFailure());
            assertEquals(1, application.getBeansOfType(BoardAnalysisCalculator.class).size());
            application.getBean(BoardAnalysisCalculator.class).request(tournament, board);
            assertThrows(BoardAnalysisException.class, () -> application.getBean(BoardAnalysisCalculator.class)
                    .request(new BoardAnalysisRequestDto(tournament, board, UUID.randomUUID())));
            verifyNoInteractions(results);
        });
        context.run(application -> {
            assertNull(application.getStartupFailure());
            assertInstanceOf(AsyncBoardAnalysisCalculator.class, application.getBean(BoardAnalysisCalculator.class));
        });
    }
}
