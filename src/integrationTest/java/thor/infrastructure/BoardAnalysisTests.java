package thor.infrastructure;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import thor.bridge_tournament.core.domain.board.Direction;
import thor.bridge_tournament.core.domain.board.PairSide;
import thor.bridge_tournament.core.exception.BoardDealStateException;
import thor.bridge_tournament.core.exception.DomainConflictException;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.exception.HandConflictConfirmationRequiredException;
import thor.bridge_tournament.core.exception.TournamentAccessException;
import thor.bridge_tournament.core.exception.TournamentSelectionChangedException;
import thor.bridge_tournament.core.exception.TournamentStateException;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.board.BoardAnalysisRequestDto;
import thor.bridge_tournament.core.port.dto.board.BoardHandConflictDto;
import thor.bridge_tournament.core.port.dto.board.BoardDetailsDto;
import thor.bridge_tournament.core.port.dto.board.DoubleDummyDto;
import thor.bridge_tournament.core.port.dto.board.RawBoardEntry;
import thor.bridge_tournament.core.port.input.BoardAnalysisService;
import thor.bridge_tournament.core.port.input.BoardDealService;
import thor.bridge_tournament.core.port.input.BoardDealService.DealClear;
import thor.bridge_tournament.core.port.input.BoardDealService.TournamentDealClear;
import thor.bridge_tournament.core.port.input.BoardMinimaxService;
import thor.bridge_tournament.core.port.input.TournamentBoardEntryService;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.input.UserService;
import thor.bridge_tournament.core.port.output.BoardAnalysisCalculator;
import thor.bridge_tournament.core.port.output.BoardResultSender;
import thor.bridge_tournament.core.port.output.TransactionalManager;
import thor.bridge_tournament.core.port.output.repository.BoardRepository;
import thor.bridge_tournament.core.port.output.repository.BoardEntryRepository;
import thor.bridge_tournament.core.port.output.repository.CurrentTournamentRepository;
import thor.bridge_tournament.infrastructure.dds.AsyncBoardAnalysisCalculator;
import thor.bridge_tournament.infrastructure.dds.DdsJavaSolver;

import java.time.Duration;
import java.util.Map;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@InfrastructureTest(properties = "spring.datasource.url=jdbc:tc:postgresql:15-alpine:///board_analysis")
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
public class BoardAnalysisTests {
    private static final String SPADES = "AKQJT98765432...";
    private static final String HEARTS = ".AKQJT98765432..";
    private static final String DIAMONDS = "..AKQJT98765432.";
    private static final String CLUBS = "...AKQJT98765432";
    private static final String ROTATED = "[Board \"1\"][Deal \"N:" + HEARTS + " " + DIAMONDS + " " + CLUBS + " " + SPADES + "\"]";
    @Autowired private BoardDealService deals;
    @Autowired private BoardMinimaxService minimax;
    @Autowired private BoardAnalysisService analysis;
    @Autowired private BoardRepository boards;
    @Autowired private BoardEntryRepository entries;
    @Autowired private TournamentBoardEntryService tournamentEntries;
    @Autowired private TournamentService tournaments;
    @Autowired private UserService users;
    @Autowired private CurrentTournamentRepository current;
    @Autowired private TransactionalManager transactions;
    @Autowired private BoardResultSender sender;
    @MockitoBean private BoardAnalysisCalculator calculator;
    private UUID td;
    private UUID otherTd;
    private UUID player;
    private UUID tournament;

    @BeforeEach
    public void fixture() {
        td = user();
        otherTd = user();
        player = user();
        tournaments.createTournament(td, null, "MP", "Асинхронный расчёт", null, false);
        tournament = current.getTournamentIdByTd(td).orElseThrow();
        tournaments.addTournamentDirector(td, otherTd);
        tournaments.addPair(td, player, user());
        deals.setHand(player, tournament, 1, Direction.N, SPADES, null);
        deals.setHand(player, tournament, 1, Direction.E, HEARTS, null);
        clearInvocations(sender, calculator);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void conflictResolutionClearsExactlyTheChosenHandsAndInvalidatesMinimax(boolean clearAll) {
        deals.setHand(player, tournament, 1, Direction.S, DIAMONDS, null);
        BoardDto original = board();
        boards.saveDetails(Map.of(original.id(), new BoardDetailsDto(original.deal(), trickCounts(5))));
        clearInvocations(calculator);
        String overlapping = "A.KQJT98765432..";
        HandConflictConfirmationRequiredException required = assertThrows(HandConflictConfirmationRequiredException.class,
                () -> deals.setHand(player, tournament, 1, Direction.W, overlapping, CLUBS));
        assertEquals(Set.of(Direction.N, Direction.E), required.getConflict().directions());
        assertEquals(original.deal(), board().deal());
        assertEquals(trickCounts(5), board().doubleDummy());

        BoardHandConflictDto.Resolution resolution = clearAll ? BoardHandConflictDto.Resolution.CLEAR_ALL
                : BoardHandConflictDto.Resolution.CLEAR_CONFLICTS;
        BoardHandConflictDto.Confirmation confirmation = new BoardHandConflictDto.Confirmation(required.getConflict(), resolution);
        if (clearAll) deals.resolveHandConflict(player, original.id(), Direction.W, overlapping, CLUBS, confirmation);
        else deals.resolveHandConflict(player, tournament, 1, Direction.W, overlapping, CLUBS, confirmation);

        assertEquals(clearAll ? Map.of("W", overlapping) : Map.of("S", DIAMONDS, "W", overlapping), board().deal().hands());
        assertNull(board().doubleDummy());
        verifyNoInteractions(calculator);
    }

    @Test
    public void explicitlyClearedConflictIsNotImmediatelyRecreated() {
        deals.setHand(player, tournament, 1, Direction.S, DIAMONDS, null);
        String overlapping = "A.KQJT98765432..";
        HandConflictConfirmationRequiredException required = assertThrows(HandConflictConfirmationRequiredException.class,
                () -> deals.setHand(player, tournament, 1, Direction.N, overlapping, SPADES));
        assertEquals(Set.of(Direction.E), required.getConflict().directions());
        BoardHandConflictDto.Confirmation confirmation = new BoardHandConflictDto.Confirmation(
                required.getConflict(), BoardHandConflictDto.Resolution.CLEAR_CONFLICTS);
        deals.resolveHandConflict(player, tournament, 1, Direction.N, overlapping, SPADES, confirmation);
        assertEquals(Map.of("N", overlapping, "S", DIAMONDS, "W", CLUBS), board().deal().hands());
        assertEquals(Direction.E, deals.restoreHand(player, tournament, 1).restoredDirection());
        assertEquals("KQJT98765432.A..", board().deal().hands().get("E"));
    }

    @Test
    public void staleConflictConfirmationCannotDeleteANewlyRecordedHand() {
        HandConflictConfirmationRequiredException first = assertThrows(HandConflictConfirmationRequiredException.class,
                () -> deals.setHand(player, tournament, 1, Direction.E, SPADES, HEARTS));
        deals.setHand(player, tournament, 1, Direction.S, DIAMONDS, null);
        BoardDto updated = board();
        BoardHandConflictDto.Confirmation stale = new BoardHandConflictDto.Confirmation(first.getConflict(), BoardHandConflictDto.Resolution.CLEAR_ALL);
        HandConflictConfirmationRequiredException next = assertThrows(HandConflictConfirmationRequiredException.class,
                () -> deals.resolveHandConflict(player, tournament, 1, Direction.E, SPADES, HEARTS, stale));
        assertEquals(updated.deal(), next.getConflict().deal());
        assertEquals(updated, board());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void clearingTheDealKeepsTheBoardAndRejectsAnOldAnalysis(boolean byId) {
        deals.setHand(player, tournament, 1, Direction.S, DIAMONDS, null);
        BoardDto original = board();
        BoardAnalysisRequestDto request = new BoardAnalysisRequestDto(tournament, original, null);
        analysis.save(request, trickCounts(5));
        assertNotNull(board().doubleDummy());
        if (byId) deals.clearDealById(player, original.id());
        else deals.clearDealByNumber(player, original.number());
        analysis.save(request, trickCounts(6));
        assertEquals(new BoardDto(original.id(), original.number(), original.dealer(), original.vulnerable()), board());
    }

    @Test
    public void clearingSharedBoardByNumberStillChecksAllItsTournamentPermissions() {
        BoardDto original = board();
        UUID director = user();
        tournaments.createTournament(director, null, "MP", "Другой турнир", null, false);
        tournaments.addBoardToTournament(original.id(), director);
        assertThrows(TournamentAccessException.class, () -> deals.clearDealByNumber(player, original.number()));
        assertThrows(TournamentAccessException.class, () -> deals.clearDealById(player, original.id()));
        assertEquals(original, board());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    public void confirmedSingleClearAlsoRemovesTheDealFromOtherTournaments(boolean byId) {
        BoardDto original = board();
        UUID another = user();
        tournaments.createTournament(another, "MP", "Другой турнир");
        UUID anotherTournament = current.getTournamentIdByTd(another).orElseThrow();
        tournaments.addBoardToTournament(original.id(), another);
        DealClear plan = deals.prepareDealClear(player, byId ? original.id() : original.number(), byId);
        assertEquals(Set.of(tournament, anotherTournament), Set.copyOf(plan.linkedTournamentIds()));
        assertEquals(original, board());
        deals.clearDeal(player, plan);
        assertNull(board().deal());
        assertNull(boards.findByTournament(anotherTournament, original.number()).orElseThrow().deal());
    }

    @Test
    public void tournamentDealClearRemovesEveryDealAndMinimaxButKeepsBoardsAndResults() {
        UUID opponent = user();
        tournaments.addPair(td, opponent, user());
        tournaments.startTournament(td, tournament);
        UUID result = tournamentEntries.addTournamentBoardEntryForPlayer(player, 1,
                new RawBoardEntry("pass", null, null, 0), opponent, PairSide.NS).entryId();
        deals.setHand(td, tournament, 2, Direction.N, SPADES, null);
        BoardDto first = board();
        BoardDto second = boards.findByTournament(tournament, 2).orElseThrow();
        boards.saveDetails(Map.of(first.id(), new BoardDetailsDto(first.deal(), trickCounts(5)),
                second.id(), new BoardDetailsDto(null, trickCounts(6))));
        TournamentDealClear plan = deals.prepareTournamentDealClear(td);
        assertThrows(TournamentAccessException.class, () -> deals.clearTournamentDeals(player, plan));

        assertEquals(2, deals.clearTournamentDeals(td, plan));
        assertEquals(Set.of(first.id(), second.id()), Set.copyOf(boards.getBoardsForTournament(tournament).stream().map(BoardDto::id).toList()));
        assertTrue(boards.getBoardsForTournament(tournament).stream().allMatch(board -> board.deal() == null && board.doubleDummy() == null));
        assertTrue(entries.findByTournamentId(tournament).stream().anyMatch(entry -> entry.id().equals(result)));
        assertEquals(0, deals.clearTournamentDeals(td, plan));
    }

    @Test
    public void tournamentDealClearRequiresConfirmationForNewSharedLinksAndProtectsFinishedTournaments() {
        BoardDto original = board();
        deals.setHand(td, tournament, 2, Direction.N, SPADES, null);
        BoardDto separate = boards.findByTournament(tournament, 2).orElseThrow();
        TournamentDealClear oldPlan = deals.prepareTournamentDealClear(td);
        UUID another = user();
        tournaments.createTournament(another, null, "MP", "Другой турнир", null, false);
        UUID anotherTournament = current.getTournamentIdByTd(another).orElseThrow();
        tournaments.addBoardToTournament(original.id(), another);
        assertThrows(DomainConflictException.class, () -> deals.clearTournamentDeals(td, oldPlan));
        assertEquals(original, board());
        assertEquals(separate, boards.findByTournament(tournament, 2).orElseThrow());

        TournamentDealClear sharedPlan = deals.prepareTournamentDealClear(td);
        assertEquals(List.of(anotherTournament), sharedPlan.sharedDeals().getFirst().otherTournamentIds());
        assertEquals(2, deals.clearTournamentDeals(td, sharedPlan));
        assertNull(boards.findByTournament(anotherTournament, original.number()).orElseThrow().deal());

        deals.setHand(td, tournament, 1, Direction.N, SPADES, null);
        TournamentDealClear review = deals.prepareTournamentDealClear(otherTd);
        tournaments.createTournament(otherTd, "MP", "Новый судейский турнир");
        assertThrows(TournamentSelectionChangedException.class, () -> deals.clearTournamentDeals(otherTd, review));
        tournaments.startTournament(another, anotherTournament);
        tournaments.setPreliminaryResultsStatus(another);
        tournaments.finishTournament(another);
        assertThrows(TournamentStateException.class, () -> deals.clearTournamentDeals(td, review));
        assertThrows(TournamentStateException.class, () -> deals.prepareDealClear(td, original.id(), true));

        tournaments.startTournament(td, tournament);
        tournaments.setPreliminaryResultsStatus(td);
        tournaments.finishTournament(td);
        assertThrows(TournamentStateException.class, () -> deals.prepareTournamentDealClear(td));
        assertNotNull(board().deal());
    }

    @Test
    public void manualCalculationRequiresFourHandsKeepsTournamentPermissionsAndNotifiesAuthorAfterSaving() {
        assertThrows(BoardDealStateException.class, () -> minimax.calculate(player, tournament, 1));
        verifyNoInteractions(calculator);
        assertTrue(deals.setHand(player, tournament, 1, Direction.S, DIAMONDS, null));
        clearInvocations(calculator);
        minimax.calculate(player, tournament, 1);
        ArgumentCaptor<BoardAnalysisRequestDto> captured = ArgumentCaptor.forClass(BoardAnalysisRequestDto.class);
        verify(calculator).request(captured.capture());
        BoardAnalysisRequestDto request = captured.getValue();
        assertEquals(player, request.requestedBy());
        assertNull(board().doubleDummy(), "The command only queues work");
        analysis.save(request, trickCounts(5));
        assertEquals(trickCounts(5), board().doubleDummy());
        verify(sender).sendMessage(eq(List.of(player)), contains("рассчитан и сохранён"));
        clearInvocations(calculator, sender);
        minimax.calculate(player, board().id());
        verify(calculator).request(captured.capture());
        BoardAnalysisRequestDto repeated = captured.getValue();
        analysis.save(repeated, trickCounts(6));
        assertEquals(trickCounts(6), board().doubleDummy(), "An explicit request can replace its previous analysis");
        clearInvocations(sender);
        analysis.reportFailure(repeated, "Ошибка DDS");
        verify(sender).sendMessage(argThat((java.util.Collection<UUID> ids) -> ids.size() == 3
                && ids.containsAll(List.of(td, otherTd, player))), contains("Ошибка DDS"));
        clearInvocations(calculator);
        UUID outsider = user();
        assertThrows(TournamentAccessException.class, () -> minimax.calculate(outsider, board().id()));
        assertThrows(TournamentAccessException.class, () -> deals.getHandForEntry(outsider, board().id(), Direction.N));
        verifyNoInteractions(calculator);
    }

    @Test
    public void standaloneHandsAndManualCalculationsWorkByIdAndChangedDealsCannotReceiveStaleAnalysis() {
        UUID author = user();
        assertNull(deals.getHandContext(author).tournamentId());
        int id = boards.save(new BoardDto(null, 42, "N", "-"));
        deals.setHand(author, id, Direction.N, SPADES, null);
        deals.setHand(author, id, Direction.E, HEARTS, null);
        assertThrows(BoardDealStateException.class, () -> minimax.calculate(author, id));
        assertTrue(deals.setHand(author, id, Direction.S, DIAMONDS, null));
        BoardDto complete = boards.getById(id).orElseThrow();
        assertEquals(CLUBS, complete.deal().hands().get("W"));
        verify(calculator).request(null, complete);
        analysis.save(null, complete, trickCounts(5));
        assertEquals(trickCounts(5), boards.getById(id).orElseThrow().doubleDummy());
        clearInvocations(calculator, sender);
        minimax.calculate(author, id);
        ArgumentCaptor<BoardAnalysisRequestDto> captured = ArgumentCaptor.forClass(BoardAnalysisRequestDto.class);
        verify(calculator).request(captured.capture());
        BoardAnalysisRequestDto request = captured.getValue();
        analysis.reportFailure(request, "Таймаут 10 с");
        verify(sender).sendMessage(argThat((java.util.Collection<UUID> ids) -> ids.size() == 1 && ids.contains(author)), contains("Таймаут 10 с"));
        clearInvocations(sender);
        analysis.save(request, trickCounts(6));
        assertEquals(trickCounts(6), boards.getById(id).orElseThrow().doubleDummy());
        verify(sender).sendMessage(eq(List.of(author)), contains("рассчитан и сохранён"));
        clearInvocations(sender);
        boards.saveDetails(Map.of(id, new BoardDetailsDto(null, null)));
        analysis.save(request, trickCounts(7));
        assertNull(boards.getById(id).orElseThrow().doubleDummy());
        verify(sender).sendMessage(eq(List.of(author)), contains("Расклад изменился"));
    }

    @Test
    public void autoRestorationSchedulesAnalysisOnlyAfterCommitAndRollsBackBothHands() {
        verifyNoInteractions(calculator);
        assertThrows(IllegalStateException.class, () -> transactions.executeTransactional(() -> {
            assertTrue(deals.setHand(player, tournament, 1, Direction.S, DIAMONDS, null));
            verifyNoInteractions(calculator);
            throw new IllegalStateException("rollback");
        }));
        assertEquals(2, board().deal().hands().size());
        verifyNoInteractions(calculator);
        transactions.executeTransactional(() -> {
            assertTrue(deals.setHand(player, tournament, 1, Direction.S, DIAMONDS, null));
            verifyNoInteractions(calculator);
        });
        ArgumentCaptor<BoardDto> request = ArgumentCaptor.forClass(BoardDto.class);
        verify(calculator).request(eq(tournament), request.capture());
        BoardDto expected = request.getValue();
        assertEquals(board(), expected);
        assertEquals(4, expected.deal().hands().size());
        var invalid = new DoubleDummyDto(Map.of("N", new DoubleDummyDto.TricksDto(14, 0, 0, 0, 0)));
        assertThrows(DomainValidationException.class, () -> analysis.save(tournament, expected, invalid));
        assertNull(board().doubleDummy());
        DoubleDummyDto calculated = trickCounts(5);
        analysis.save(tournament, expected, calculated);
        analysis.save(tournament, expected, trickCounts(6));
        assertEquals(calculated, board().doubleDummy(), "A late callback must not replace an already available table");
        assertEquals(expected.deal(), board().deal());
    }

    @Test
    public void changedDealAndImportedAnalysisRejectStaleResultsAndFailuresNotifyAllDirectorsInOneBatch() {
        deals.setHand(player, tournament, 1, Direction.S, DIAMONDS, null);
        BoardDto old = board();
        deals.addPbn(td, ROTATED);
        BoardDto updated = board();
        assertNotEquals(old.deal(), updated.deal());
        analysis.save(tournament, old, trickCounts(5));
        analysis.reportFailure(tournament, old, "Просроченный ответ");
        assertNull(board().doubleDummy());
        verifyNoInteractions(sender);
        analysis.reportFailure(tournament, updated, "Таймаут 10 с");
        verify(sender).sendMessage(argThat((java.util.Collection<UUID> recipients) -> recipients.size() == 2 && recipients.containsAll(List.of(td, otherTd))),
                contains("сдачи 1 в турнире «Асинхронный расчёт»: Таймаут 10 с"));
        clearInvocations(calculator, sender);
        deals.addPbn(td, ROTATED + "[DoubleDummyTricks \"0123456789abcd012345\"]");
        DoubleDummyDto imported = board().doubleDummy();
        assertNotNull(imported);
        verifyNoInteractions(calculator);
        analysis.save(tournament, updated, trickCounts(5));
        analysis.reportFailure(tournament, updated, "Поздняя ошибка");
        assertEquals(imported, board().doubleDummy());
        verifyNoInteractions(sender);
    }

    @Test
    public void completeManualDealTraversesRealNativeAdapterAndPersistsAllTwentyValues() throws Exception {
        var saved = new CompletableFuture<Void>();
        BoardAnalysisService callback = new BoardAnalysisService() {
            @Override
            public void save(BoardAnalysisRequestDto request, DoubleDummyDto result) {
                analysis.save(request, result);
                saved.complete(null);
            }

            @Override
            public void reportFailure(BoardAnalysisRequestDto request, String reason) {
                saved.completeExceptionally(new AssertionError(reason));
            }
        };
        try (var adapter = new AsyncBoardAnalysisCalculator(new DdsJavaSolver(""), callback, Duration.ofSeconds(10), 2)) {
            doAnswer(call -> {
                adapter.request(call.getArgument(0), call.getArgument(1));
                return null;
            }).when(calculator).request(any(), any());
            deals.setHand(player, tournament, 1, Direction.S, DIAMONDS, null);
            saved.get(10, TimeUnit.SECONDS);
            DoubleDummyDto result = board().doubleDummy();
            assertEquals(Map.of("N", new DoubleDummyDto.TricksDto(0, 13, 0, 13, 0),
                    "E", new DoubleDummyDto.TricksDto(13, 0, 13, 0, 0),
                    "S", new DoubleDummyDto.TricksDto(0, 13, 0, 13, 0),
                    "W", new DoubleDummyDto.TricksDto(13, 0, 13, 0, 0)), result.tricks());
            verifyNoInteractions(sender);
        }
    }

    private BoardDto board() {
        return boards.findByTournament(tournament, 1).orElseThrow();
    }

    private DoubleDummyDto trickCounts(int value) {
        var tricks = new DoubleDummyDto.TricksDto(value, value, value, value, value);
        return new DoubleDummyDto(Map.of("N", tricks, "E", tricks, "S", tricks, "W", tricks));
    }

    private UUID user() {
        return users.register(new UserDto(null, null, "Иван", "Иванов", 5d));
    }
}
