package thor.infrastructure;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import thor.bridge_tournament.core.domain.board.PairSide;
import thor.bridge_tournament.core.domain.board.Direction;
import thor.bridge_tournament.core.domain.board.BoardEntryStatus;
import thor.bridge_tournament.core.domain.settings.SettingKey;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.domain.movement.MovementBodyNode;
import thor.bridge_tournament.core.exception.BoardDealStateException;
import thor.bridge_tournament.core.exception.BoardNotFoundException;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.exception.HandConflictConfirmationRequiredException;
import thor.bridge_tournament.core.exception.HandOverwriteConfirmationRequiredException;
import thor.bridge_tournament.core.exception.TournamentAccessException;
import thor.bridge_tournament.core.exception.TournamentSelectionChangedException;
import thor.bridge_tournament.core.exception.TournamentStateException;
import thor.bridge_tournament.core.port.dto.board.BoardHandContextDto;
import thor.bridge_tournament.core.port.dto.board.BoardDetailsDto;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.movement.MovementDto;
import thor.bridge_tournament.core.port.dto.board.RawBoardEntry;
import thor.bridge_tournament.core.port.dto.board.BoardEntryConfirmationOutcome;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.board.DealDto;
import thor.bridge_tournament.core.port.dto.board.PairBoardResult;
import thor.bridge_tournament.core.port.dto.tournament.TournamentChoiceDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentProtocolDto;
import thor.bridge_tournament.core.port.input.*;
import thor.bridge_tournament.core.port.output.repository.BoardRepository;
import thor.bridge_tournament.core.port.output.repository.CurrentTournamentRepository;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

@InfrastructureTest(properties = {"spring.datasource.url=jdbc:tc:postgresql:15-alpine:///pbn_imports",
        "spring.jpa.properties.hibernate.generate_statistics=true"})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
public class PbnImportTests {
    private static final String SPADES = "AKQJT98765432...";
    private static final String HEARTS = ".AKQJT98765432..";
    private static final String EXAMPLE_HAND = "AT64..J9854.KQJ6";
    @Autowired private BoardDealService deals;
    @Autowired private BoardService boards;
    @Autowired private BoardRepository repository;
    @Autowired private TournamentService tournaments;
    @Autowired private MovementService movements;
    @Autowired private UserService users;
    @Autowired private TournamentBoardEntryService entries;
    @Autowired private BoardEntryService standalone;
    @Autowired private BoardEntryEditService edits;
    @Autowired private BoardEntryConfirmationService approvals;
    @Autowired private UserSettingsService settings;
    @Autowired private TournamentResultService results;
    @Autowired private CurrentTournamentRepository current;
    @Autowired private EntityManagerFactory entityManagerFactory;
    private final Map<Integer, Integer> ids = new HashMap<>();
    private UUID td;
    private UUID north;
    private UUID east;
    private UUID tournament;
    private String firstFile;
    private String secondFile;
    private final RawBoardEntry invalidLead = new RawBoardEntry("4S", "N", "cK", 0);

    @Test
    public void manualHandsUsePlayerTournamentFirstAndPersistIndependentlyWithSafeOverwrite() {
        tournaments.createTournament(north, null, "IMP", "Другой турнир судьи", null, false);
        UUID directorTournament = current.getTournamentIdByTd(north).orElseThrow();
        assertEquals(List.of(new TournamentChoiceDto(tournament, "PBN import", false),
                new TournamentChoiceDto(directorTournament, "Другой турнир судьи", true)), deals.getTournamentChoices(north));
        BoardHandContextDto context = deals.getHandContext(north);
        assertEquals(tournament, context.tournamentId());
        assertFalse(context.directorFallback());
        BoardHandContextDto tdContext = deals.getHandContext(td);
        assertTrue(tdContext.directorFallback());
        assertEquals("PBN import", tdContext.tournamentName());
        assertNull(deals.getHandContext(user()).tournamentId());
        assertTrue(deals.getTournamentChoices(td).isEmpty());

        assertThrows(TournamentAccessException.class, () -> results.getReport(north, tournament, Optional.empty()));
        assertEquals(directorTournament, results.getReport(north, directorTournament, Optional.empty()).results().tournament().id());
        deals.setHand(north, directorTournament, 1, Direction.N, SPADES, null);
        assertEquals(Map.of("N", SPADES), repository.findByTournament(directorTournament, 1).orElseThrow().deal().hands());
        assertNull(repository.getById(ids.get(1)).orElseThrow().deal());
        deals.clearDealByNumber(north, directorTournament, 1);
        assertNull(repository.findByTournament(directorTournament, 1).orElseThrow().deal());
        tournaments.createTournament(north, null, "MP", "Новый турнир судьи", null, false);
        assertThrows(TournamentSelectionChangedException.class, () -> deals.clearDealByNumber(north, directorTournament, 1));

        deals.setHand(north, tournament, 1, Direction.N, SPADES, null);
        deals.setHand(east, tournament, 1, Direction.E, HEARTS, null);
        BoardDto partial = repository.getById(ids.get(1)).orElseThrow();
        assertEquals(Map.of("N", SPADES, "E", HEARTS), partial.deal().hands());
        HandOverwriteConfirmationRequiredException conflict = assertThrows(HandOverwriteConfirmationRequiredException.class,
                () -> deals.setHand(north, tournament, 1, Direction.N, EXAMPLE_HAND, null));
        assertEquals(SPADES, conflict.getPreviousHand());
        assertThrows(HandOverwriteConfirmationRequiredException.class,
                () -> deals.setHand(north, tournament, 1, Direction.N, EXAMPLE_HAND, "stale"));
        assertEquals(partial, repository.getById(ids.get(1)).orElseThrow());
        deals.setHand(north, tournament, 1, Direction.N, EXAMPLE_HAND, conflict.getPreviousHand());
        BoardDto changed = repository.getById(ids.get(1)).orElseThrow();
        assertEquals(Map.of("N", EXAMPLE_HAND, "E", HEARTS), changed.deal().hands());
        assertThrows(HandConflictConfirmationRequiredException.class, () -> deals.setHand(east, tournament, 1, Direction.S, HEARTS, null));
        assertEquals(changed, repository.getById(ids.get(1)).orElseThrow());
        assertThrows(DomainValidationException.class, () -> deals.setHand(north, tournament, 50, Direction.N, "A...", null));
        assertTrue(repository.findByTournament(tournament, 50).isEmpty());
        deals.setHand(north, tournament, 50, Direction.N, EXAMPLE_HAND, null);
        assertEquals(Map.of("N", EXAMPLE_HAND), repository.findByTournament(tournament, 50).orElseThrow().deal().hands());
        // Unknown opening hand permits input; once known it is checked, with no retroactive validation.
        tournaments.startTournament(td);
        var unknownLead = new RawBoardEntry("4S", "N", "cA", 0);
        assertDoesNotThrow(() -> entries.addTournamentBoardEntryForPlayer(north, 50, unknownLead, east, PairSide.NS));
        deals.setHand(east, tournament, 50, Direction.E, HEARTS, null);
        assertThrows(DomainValidationException.class,
                () -> entries.addTournamentBoardEntryForPlayer(north, 50, unknownLead, east, PairSide.NS));
        assertEquals(1, results.getProtocols(td).stream().filter(protocol -> protocol.board().number() == 50)
                .flatMap(protocol -> protocol.protocol().keySet().stream()).count());
    }

    @ParameterizedTest
    @EnumSource(TournamentStatus.class)
    public void manualHandAccessDependsOnStateAndFinishedTournamentNeverOverwritesExistingHand(TournamentStatus status) {
        deals.setHand(north, tournament, 1, Direction.N, SPADES, null);
        advanceTo(status);
        if (status == TournamentStatus.FINISHED) {
            assertEquals(tournament, deals.getHandContext(north).tournamentId());
            assertThrows(TournamentAccessException.class, () -> deals.getHandForEntry(north, ids.get(1), Direction.E));
            assertThrows(TournamentStateException.class, () -> deals.getHandForEntry(td, ids.get(1), Direction.N));
            assertThrows(TournamentAccessException.class, () -> deals.setHand(north, tournament, 1, Direction.E, HEARTS, null));
            assertTrue(deals.getHandContext(td).directorFallback());
            deals.setHand(td, tournament, 1, Direction.E, HEARTS, null);
            assertThrows(TournamentStateException.class, () -> deals.setHand(td, tournament, 1, Direction.N, EXAMPLE_HAND, SPADES));
            tournaments.createTournament(north, null, "MP", "Активный турнир судьи", null, false);
            assertEquals(tournament, deals.getHandContext(north).tournamentId());
        } else {
            assertEquals(tournament, deals.getHandContext(north).tournamentId());
            deals.setHand(north, tournament, 1, Direction.E, HEARTS, null);
            deals.setHand(north, tournament, 1, Direction.N, EXAMPLE_HAND, SPADES);
            assertEquals(EXAMPLE_HAND, repository.getById(ids.get(1)).orElseThrow().deal().hands().get("N"));
        }
        assertEquals(HEARTS, repository.getById(ids.get(1)).orElseThrow().deal().hands().get("E"));
    }

    @Test
    public void movementRangeAndChangedCurrentTournamentAreCheckedBeforeManualWrite() {
        tournaments.createTournament(td, 2, "MP", "С движением", 1, true);
        UUID moving = current.getTournamentIdByTd(td).orElseThrow();
        assertThrows(BoardNotFoundException.class, () -> deals.getHandForEntry(td, moving, 3, Direction.N));
        deals.setHand(td, moving, 1, Direction.N, SPADES, null);
        assertThrows(BoardNotFoundException.class, () -> deals.setHand(td, moving, 3, Direction.N, SPADES, null));
        assertEquals(2, repository.getBoardsForTournament(moving).size());
        assertThrows(TournamentSelectionChangedException.class, () -> deals.setHand(td, tournament, 1, Direction.N, HEARTS, null));
        assertThrows(TournamentSelectionChangedException.class, () -> deals.setHand(north, moving, 2, Direction.N, HEARTS, null));
        assertNull(repository.findByTournament(moving, 2).orElseThrow().deal());
        assertNull(repository.getById(ids.get(1)).orElseThrow().deal());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void thirdHandAutomaticallyRestoresTheFourthWithTheSamePermissions(boolean finished) {
        assertNull(deals.getHandForEntry(north, tournament, 50, Direction.N));
        assertTrue(repository.findByTournament(tournament, 50).isEmpty(), "Checking a hand must not create a board");
        deals.setHand(north, tournament, 1, Direction.N, SPADES, null);
        assertEquals(SPADES, deals.getHandForEntry(north, tournament, 1, Direction.N));
        deals.setHand(east, tournament, 1, Direction.E, HEARTS, null);
        assertThrows(BoardDealStateException.class, () -> deals.restoreHand(north, tournament, 1));
        if (finished) advanceTo(TournamentStatus.FINISHED);
        UUID author = finished ? td : north;
        if (finished) assertThrows(TournamentStateException.class, () -> deals.setHand(author, tournament, 1, Direction.S, SPADES, null));
        else assertThrows(HandConflictConfirmationRequiredException.class, () -> deals.setHand(author, tournament, 1, Direction.S, SPADES, null));
        assertEquals(2, repository.getById(ids.get(1)).orElseThrow().deal().hands().size());
        String fourthHand = "...AKQJT98765432";
        assertTrue(deals.setHand(author, tournament, 1, Direction.S, "..AKQJT98765432.", null));
        assertThrows(BoardDealStateException.class, () -> deals.restoreHand(author, tournament, 1));
        BoardDto completed = repository.getById(ids.get(1)).orElseThrow();
        assertEquals(Map.of("N", SPADES, "E", HEARTS, "S", "..AKQJT98765432.", "W", fourthHand), completed.deal().hands());
        if (finished) {
            assertThrows(TournamentStateException.class, () -> deals.getHandForEntry(td, tournament, 1, Direction.W));
            assertThrows(TournamentStateException.class, () -> deals.clearDealById(td, completed.id()));
            assertThrows(TournamentStateException.class, () -> deals.clearDealByNumber(td, 1));
        } else {
            assertEquals(fourthHand, deals.getHandForEntry(north, tournament, 1, Direction.W));
            assertThrows(HandConflictConfirmationRequiredException.class, () -> deals.setHand(north, tournament, 1, Direction.N, EXAMPLE_HAND, SPADES));
            assertFalse(deals.setHand(north, tournament, 1, Direction.N, SPADES, SPADES));
        }
        assertEquals(completed, repository.getById(ids.get(1)).orElseThrow());
    }

    @Test
    public void finishedPbnCanCompleteCompatiblePartialDealAndManualReplacementClearsStaleAnalysis() {
        BoardDto imported = repository.getById(boards.addBoard(1, firstFile)).orElseThrow();
        String northHand = imported.deal().hands().get("N");
        repository.saveDetails(Map.of(ids.get(1), new BoardDetailsDto(null, imported.doubleDummy())));
        deals.setHand(north, tournament, 1, Direction.N, northHand, null);
        advanceTo(TournamentStatus.FINISHED);
        assertEquals(16, deals.addPbn(td, firstFile.replaceAll("\\[Ability[^]]*]", "")));
        BoardDto completed = repository.getById(ids.get(1)).orElseThrow();
        assertEquals(imported.deal(), completed.deal());
        assertEquals(imported.doubleDummy(), completed.doubleDummy());

        tournaments.createTournament(td, null, "MP", "Таблица взяток", null, false);
        UUID fresh = current.getTournamentIdByTd(td).orElseThrow();
        deals.addPbn(td, "[Board \"1\"][DoubleDummyTricks \"0123456789abcd012345\"]");
        deals.setHand(td, fresh, 1, Direction.N, SPADES, null);
        BoardDto original = repository.findByTournament(fresh, 1).orElseThrow();
        assertNotNull(original.doubleDummy());
        deals.setHand(td, fresh, 1, Direction.N, SPADES, SPADES);
        assertEquals(original, repository.findByTournament(fresh, 1).orElseThrow());
        deals.setHand(td, fresh, 1, Direction.N, EXAMPLE_HAND, SPADES);
        assertNull(repository.findByTournament(fresh, 1).orElseThrow().doubleDummy());
    }

    private void advanceTo(TournamentStatus status) {
        if (status != TournamentStatus.CREATED) tournaments.startTournament(td);
        if (status == TournamentStatus.PRELIMINARY_RESULTS || status == TournamentStatus.FINISHED) tournaments.setPreliminaryResultsStatus(td);
        if (status == TournamentStatus.FINISHED) tournaments.finishTournament(td);
    }

    @BeforeEach
    public void fixture() throws Exception {
        firstFile = Files.readString(Path.of("src/test/resources/pbn/deals-1-16.pbn"));
        secondFile = Files.readString(Path.of("src/test/resources/pbn/deals-23-30.pbn"));
        td = user();
        north = user();
        east = user();
        tournaments.createTournament(td, null, "MP", "PBN import", null, false);
        tournament = current.getTournamentIdByTd(td).orElseThrow();
        tournaments.addPair(td, north, user());
        tournaments.addPair(td, east, user());
        for (int number : new int[]{1, 23, 24, 25, 99}) {
            int id = boards.addBoard(number);
            ids.put(number, id);
            tournaments.addBoardToTournament(id, td);
        }
    }

    @ParameterizedTest
    @EnumSource(TournamentStatus.class)
    public void importsMissingBoardsAndReplacesExistingDealsExceptInFinishedTournaments(TournamentStatus status) {
        assertEquals(16, deals.addPbn(td, firstFile));
        assertEquals(8, deals.addPbn(td, secondFile.replace("[Board \"24\"]", "[Board \"124\"]")
                .replace("[Board \"25\"]", "[Board \"125\"]")));
        BoardDto oldFirst = repository.getById(ids.get(1)).orElseThrow();
        DealDto old23 = repository.getById(ids.get(23)).orElseThrow().deal();
        if (status != TournamentStatus.CREATED) tournaments.startTournament(td);
        if (status == TournamentStatus.PRELIMINARY_RESULTS || status == TournamentStatus.FINISHED) tournaments.setPreliminaryResultsStatus(td);
        if (status == TournamentStatus.FINISHED) tournaments.finishTournament(td);
        boolean finished = status == TournamentStatus.FINISHED;

        assertEquals(finished ? 0 : 16, deals.addPbn(td, firstFile.replace("[Deal \"N:", "[Deal \"E:")));
        BoardDto updated = repository.getById(ids.get(1)).orElseThrow();
        assertEquals(oldFirst.dealer(), updated.dealer());
        assertEquals(oldFirst.vulnerable(), updated.vulnerable());
        assertEquals(oldFirst.deal().hands().get(finished ? "N" : "W"), updated.deal().hands().get("N"));
        assertEquals(finished ? 2 : 8, deals.addPbn(td, secondFile.replace("[Deal \"S:", "[Deal \"N:")));
        assertEquals(finished, old23.equals(repository.getById(ids.get(23)).orElseThrow().deal()));
        assertNotNull(repository.getById(ids.get(24)).orElseThrow().deal());
        assertNotNull(repository.getById(ids.get(25)).orElseThrow().deal());
        assertNull(repository.getById(ids.get(99)).orElseThrow().deal());
        assertEquals(finished ? 0 : 8, deals.addPbn(td, secondFile));
    }

    @Test
    public void emptyFreeTournamentImportsBoardsBeforeStartAndRepeatImportKeepsTheirIds() {
        tournaments.createTournament(td, null, "MP", "PBN до старта", null, false);
        UUID emptyTournament = current.getTournamentIdByTd(td).orElseThrow();
        assertTrue(repository.getBoardsForTournament(emptyTournament).isEmpty());
        assertEquals(16, deals.addPbn(td, firstFile));
        List<BoardDto> imported = repository.getBoardsForTournament(emptyTournament);
        assertEquals(IntStream.rangeClosed(1, 16).boxed().toList(), imported.stream().map(BoardDto::number).sorted().toList());
        assertTrue(imported.stream().allMatch(board -> board.deal() != null && board.doubleDummy() != null));
        assertEquals(16, deals.addPbn(td, firstFile));
        assertEquals(Set.copyOf(imported), Set.copyOf(repository.getBoardsForTournament(emptyTournament)));
        assertTrue(results.getProtocols(td).stream().allMatch(protocol -> protocol.protocol().isEmpty()));
    }

    @Test
    public void oldApprovedAndDraftEntriesSurviveImportButNewPlayerAndFixInputValidateTheOpeningLead() {
        tournaments.startTournament(td);
        PairBoardResult original = entries.addTournamentBoardEntryForPlayer(north, 1, invalidLead, east, PairSide.NS);
        settings.setSetting(east, SettingKey.REQUEST_RESULT_CONFIRMATION.name(), "true");
        PairBoardResult draft = entries.addTournamentBoardEntryForPlayer(north, 23, invalidLead, east, PairSide.NS);
        assertEquals(BoardEntryStatus.DRAFT, draft.status());
        assertEquals(16, deals.addPbn(td, firstFile));
        assertEquals(8, deals.addPbn(td, secondFile));
        assertEquals(1, results.getProtocols(td).stream().flatMap(protocol -> protocol.protocol().keySet().stream()).count());
        assertEquals(BoardEntryConfirmationOutcome.APPROVED, approvals.confirm(east, draft.entryId(), draft.revision()));
        assertEquals(2, results.getProtocols(td).stream().flatMap(protocol -> protocol.protocol().keySet().stream()).count());
        settings.setSetting(east, SettingKey.REQUEST_RESULT_CONFIRMATION.name(), "false");

        BoardEntryDto last = edits.getLastEntry(north).entry();
        assertThrows(DomainValidationException.class, () -> edits.updateLastEntry(north, last.id(), last.revision(), invalidLead));
        PairBoardResult fixed = edits.updateLastEntry(north, last.id(), last.revision(), new RawBoardEntry("4S", "N", "cA", 0));
        assertNull(fixed.warning());
        assertThrows(DomainValidationException.class, () -> entries.addTournamentBoardEntryForPlayer(north, 24, invalidLead, east, PairSide.NS));
        assertDoesNotThrow(() -> entries.addTournamentBoardEntryForPlayer(north, 24, new RawBoardEntry("pass", null, null, 0), east, PairSide.NS));
        PairBoardResult judicial = entries.addTournamentBoardEntryByTd(td, 1, invalidLead, north, east);
        assertEquals(original.entryId(), judicial.entryId());
        assertTrue(judicial.warning().contains("cK"));
        assertTrue(judicial.warning().contains("E"));
        assertNotNull(edits.updateLastEntry(td, judicial.entryId(), judicial.revision(), invalidLead).warning());
        assertFalse(results.getProtocols(td).isEmpty());

        int standaloneBoard = boards.addBoard(1, firstFile);
        assertThrows(DomainValidationException.class, () -> standalone.addBoardEntryImps(north, standaloneBoard, invalidLead, 0d));
        assertNull(standalone.addBoardEntryImps(north, standaloneBoard, new RawBoardEntry("4S", "N", "cA", 0), 0d).warning());
    }

    @Test
    public void rejectsUnauthorizedAndMalformedImportsWithoutPartialUpdatesAndRequiresTheRequestedBoard() {
        assertThrows(DomainValidationException.class, () -> boards.addBoard(999, firstFile));
        assertThrows(DomainValidationException.class, () -> deals.addPbn(td, firstFile + "\n[Board \"99\"][Deal \"N:- - - -\"]"));
        UUID outsider = user();
        current.switchTd(tournament, outsider);
        assertThrows(TournamentAccessException.class, () -> deals.addPbn(outsider, firstFile));
        assertEquals(5, repository.getBoardsForTournament(tournament).size());
        assertTrue(repository.getBoardsForTournament(tournament).stream().allMatch(board -> board.deal() == null));
    }

    @Test
    public void protocolsFetchAllSixteenDealsAndEntriesInBulkOutsideTransaction() {
        for (int number = 2; number <= 16; number++) tournaments.addBoardToTournament(boards.addBoard(number), td);
        assertEquals(16, deals.addPbn(td, firstFile));
        tournaments.startTournament(td);
        for (int number = 1; number <= 16; number++) entries.addTournamentBoardEntryByTd(td, number,
                new RawBoardEntry("pass", null, null, 0), north, east);
        Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.clear();
        List<TournamentProtocolDto> protocols = results.getProtocols(td);
        assertEquals(16, protocols.stream().filter(protocol -> protocol.board().deal() != null).count());
        assertEquals(16, protocols.stream().filter(protocol -> protocol.board().doubleDummy() != null).count());
        assertTrue(protocols.stream().flatMap(protocol -> protocol.protocol().keySet().stream())
                .allMatch(entry -> entry.board().doubleDummy() != null));
        assertEquals(16, protocols.stream().flatMap(protocol -> protocol.protocol().keySet().stream()).count());
        assertTrue(statistics.getPrepareStatementCount() <= 7, "Loading sixteen deals must not query each board separately: " + statistics.getPrepareStatementCount());
    }

    @Test
    public void optionalAnalysisIsSavedWithStandaloneBoardsAndChangedDealsClearStaleTables() {
        int standaloneId = boards.addBoard(1, firstFile);
        BoardDto standaloneBoard = repository.getById(standaloneId).orElseThrow();
        assertEquals(9, standaloneBoard.doubleDummy().tricks().get("N").hearts());
        assertEquals(16, deals.addPbn(td, firstFile));
        BoardDto original = repository.getById(ids.get(1)).orElseThrow();
        String withoutAnalysis = firstFile.replaceAll("\\[Ability[^]]*]", "");
        assertEquals(16, deals.addPbn(td, withoutAnalysis));
        assertEquals(original.doubleDummy(), repository.getById(ids.get(1)).orElseThrow().doubleDummy());
        assertEquals(16, deals.addPbn(td, withoutAnalysis.replace("[Deal \"N:", "[Deal \"E:")));
        BoardDto changed = repository.getById(ids.get(1)).orElseThrow();
        assertNotEquals(original.deal(), changed.deal());
        assertNull(changed.doubleDummy());
        tournaments.startTournament(td);
        tournaments.setPreliminaryResultsStatus(td);
        tournaments.finishTournament(td);
        String analysis = "[Board \"1\"][DoubleDummyTricks \"0123456789abcd012345\"]";
        assertEquals(1, deals.addPbn(td, analysis));
        BoardDto filled = repository.getById(ids.get(1)).orElseThrow();
        assertEquals(changed.deal(), filled.deal());
        assertNotNull(filled.doubleDummy());
        assertEquals(0, deals.addPbn(td, analysis.replace("01234", "11234")));
        assertEquals(filled, repository.getById(ids.get(1)).orElseThrow());
        assertEquals(0, deals.addPbn(td, firstFile));
        assertEquals(filled, repository.getById(ids.get(1)).orElseThrow());
        assertEquals(1, deals.addPbn(td, analysis.replace("Board \"1\"", "Board \"99\"")));
        assertNull(repository.getById(ids.get(99)).orElseThrow().deal());
        assertNotNull(repository.getById(ids.get(99)).orElseThrow().doubleDummy());
    }

    @Test
    public void movingTournamentCreatesEmptyBoardsImmediatelyAndPreservesImportedDealsWhenStarted() {
        tournaments.createTournament(td, 16, "MP", "Расклады до старта", 1, true);
        UUID movingTournament = current.getTournamentIdByTd(td).orElseThrow();
        List<BoardDto> created = repository.getBoardsForTournament(movingTournament);
        assertEquals(IntStream.rangeClosed(1, 16).boxed().toList(), created.stream().map(BoardDto::number).sorted().toList());
        assertTrue(created.stream().allMatch(board -> board.deal() == null));
        assertEquals(16, deals.addPbn(td, firstFile));
        List<BoardDto> imported = repository.getBoardsForTournament(movingTournament);
        assertTrue(imported.stream().allMatch(board -> board.deal() != null));
        assertEquals(created.stream().map(BoardDto::id).sorted().toList(), imported.stream().map(BoardDto::id).sorted().toList());
        assertEquals(0, deals.addPbn(td, secondFile));
        assertEquals(Set.copyOf(imported), Set.copyOf(repository.getBoardsForTournament(movingTournament)));
        tournaments.addPair(td, north, user());
        tournaments.addPair(td, east, user());
        movements.addMovement(new MovementDto("howell", 1, 2, List.of(new MovementBodyNode(1, 2, 1, 1, 0))));

        tournaments.startTournament(td);

        assertEquals(Set.copyOf(imported), Set.copyOf(repository.getBoardsForTournament(movingTournament)));
        assertEquals(IntStream.rangeClosed(1, 16).boxed().toList(), movements.getMovementCard(north).getFirst().boards().stream().sorted().toList());
    }

    private UUID user() { return users.register(new UserDto(null, null, "Иван", "Иванов", 5d)); }
}
