package thor.infrastructure;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import thor.bridge_tournament.core.domain.board.PairSide;
import thor.bridge_tournament.core.domain.board.BoardEntryStatus;
import thor.bridge_tournament.core.domain.settings.SettingKey;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.domain.movement.MovementBodyNode;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.movement.MovementDto;
import thor.bridge_tournament.core.port.dto.board.RawBoardEntry;
import thor.bridge_tournament.core.port.dto.board.BoardEntryConfirmationOutcome;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.board.DealDto;
import thor.bridge_tournament.core.port.dto.board.PairBoardResult;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentProtocolDto;
import thor.bridge_tournament.core.port.input.*;
import thor.bridge_tournament.core.port.output.repository.BoardRepository;
import thor.bridge_tournament.core.port.output.repository.CurrentTournamentRepository;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

@InfrastructureTest(properties = {"spring.datasource.url=jdbc:tc:postgresql:15-alpine:///pbn_imports",
        "spring.jpa.properties.hibernate.generate_statistics=true"})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
public class PbnImportTests {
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
        assertThrows(DomainValidationException.class, () -> deals.addPbn(outsider, firstFile));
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
