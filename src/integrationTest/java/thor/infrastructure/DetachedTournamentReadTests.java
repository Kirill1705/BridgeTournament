package thor.infrastructure;

import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import thor.bridge_tournament.core.domain.CurrentTournamentManager;
import thor.bridge_tournament.core.domain.tournament.TournamentNode;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.exception.TournamentParticipationException;
import thor.bridge_tournament.core.exception.TournamentStateException;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.board.RawBoardEntry;
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.dto.tournament.CurrentTournamentsDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentPlayers;
import thor.bridge_tournament.core.port.dto.tournament.TournamentSummaryDto;
import thor.bridge_tournament.core.port.dto.tournament_result.PersonalTournamentResultsDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentResultsDto;
import thor.bridge_tournament.core.port.input.BoardService;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.input.UserService;
import thor.bridge_tournament.core.port.input.TournamentResultService;
import thor.bridge_tournament.core.port.input.TournamentBoardEntryService;
import thor.bridge_tournament.core.port.output.repository.BoardEntryRepository;
import thor.bridge_tournament.core.port.output.repository.BoardRepository;
import thor.bridge_tournament.core.port.output.repository.PairRepository;
import thor.bridge_tournament.core.port.output.repository.TournamentNodeRepository;
import thor.bridge_tournament.core.port.output.repository.TournamentRepository;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@InfrastructureTest(properties = {
        "spring.datasource.url=jdbc:tc:postgresql:15-alpine:///detached_tournament_reads",
        "spring.jpa.properties.hibernate.generate_statistics=true",
        "spring.jpa.properties.hibernate.query.fail_on_pagination_over_collection_fetch=true"
})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
public class DetachedTournamentReadTests {
    @Autowired private TournamentService tournaments;
    @Autowired private UserService users;
    @Autowired private CurrentTournamentManager current;
    @Autowired private TournamentRepository tournamentRepository;
    @Autowired private TournamentNodeRepository nodes;
    @Autowired private PairRepository pairs;
    @Autowired private BoardService boards;
    @Autowired private BoardRepository boardRepository;
    @Autowired private BoardEntryRepository entries;
    @Autowired private TournamentBoardEntryService tournamentEntries;
    @Autowired private TournamentResultService results;
    @Autowired private PlatformTransactionManager transactions;
    @Autowired private EntityManagerFactory entityManagerFactory;
    @Autowired private JdbcTemplate jdbc;

    private Fixture fixture;
    private Statistics statistics;

    @BeforeAll
    public void createCommittedFixture() {
        // Only setup has an outer transaction. Reads must work as in a Telegram update handler.
        // The dedicated Testcontainers database is discarded with this test context.
        fixture = new TransactionTemplate(transactions).execute(status -> {
            UUID owner = users.register(new UserDto(null, "owner", "Анна", "Орлова", 1.0));
            UUID director = users.register(new UserDto(null, null, "Борис", "Иванов", 2.0));
            tournaments.createTournament(owner, 4, "IMP", "Detached reads", 2, true);
            tournaments.addTournamentDirector(owner, director);
            UUID tournamentId = current.getByTd(owner).getUuid();
            List<UUID> players = IntStream.rangeClosed(1, 4)
                    .mapToObj(i -> users.register(new UserDto(null, "player" + i, "Игрок" + i, "Фамилия", 3.0)))
                    .toList();
            tournaments.addPair(owner, players.get(0), players.get(1));
            tournaments.addPair(owner, players.get(2), players.get(3));
            List<PairDto> pairs = tournaments.getAllPlayers(owner).pairs();
            PairDto ns = pairs.get(0);
            PairDto ew = pairs.get(1);
            nodes.addNodes(List.of(
                    new TournamentNode(null, tournamentId, 1, 1, List.of(1, 2), ns, ew),
                    new TournamentNode(null, tournamentId, 2, 1, List.of(3, 4), ew, ns)));
            var boardIds = new ArrayList<Integer>();
            var entryIds = new ArrayList<UUID>();
            for (int number = 1; number <= 2; number++) {
                int boardId = boardRepository.findByTournament(tournamentId, number).orElseThrow().id();
                boardIds.add(boardId);
                BoardDto board = boardRepository.getById(boardId).orElseThrow();
                entryIds.add(entries.save(new BoardEntryDto(null, board, ns, ew, ns.firstPlayer(), "pass", null, null, 0, 0)));
                entryIds.add(entries.save(new BoardEntryDto(null, board, ew, ns, ew.firstPlayer(), "pass", null, null, 0, 0)));
            }
            BoardDto board = boardRepository.getById(boardIds.getLast()).orElseThrow();
            entryIds.add(entries.save(new BoardEntryDto(null, board, null, null, ns.secondPlayer(), "pass", null, null, 0, 0)));
            TournamentNode firstMeeting = nodes.findNode(ns.firstPlayer().id(), tournamentId, 1).orElseThrow();
            // Tournament protocols include only entries explicitly attached to a meeting.
            for (int i = 0; i < entryIds.size() - 1; i += 2) {
                nodes.addEntry(firstMeeting.id(), entryIds.get(i));
            }
            return new Fixture(owner, director, tournamentId, ns, ew, List.copyOf(boardIds), List.copyOf(entryIds));
        });
        statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
    }

    @BeforeEach
    public void resetQueryCount() {
        statistics.clear();
    }

    @Test
    public void readsTournamentAndDirectorProfilesWithoutCallerTransaction() {
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
        TournamentDto tournament = tournamentRepository.getById(fixture.tournamentId());
        assertEquals(Set.of(fixture.owner(), fixture.director()), Set.copyOf(tournament.tds()));
        Map<UUID, UserDto> profiles = tournaments.getTds(fixture.director()).stream()
                .collect(Collectors.toMap(UserDto::id, profile -> profile));
        assertEquals(Set.of(fixture.owner(), fixture.director()), profiles.keySet());
        assertEquals("Анна", profiles.get(fixture.owner()).name());
        assertEquals("Иванов", profiles.get(fixture.director()).surname());
        assertNull(profiles.get(fixture.director()).username());
    }

    @Test
    public void readsPersonalResultsWithPlayersAndOpponentsInBulkWithoutCallerTransaction() {
        PersonalTournamentResultsDto report = results.getPersonalResultsByTd(fixture.director(), fixture.ns().firstPlayer().id());
        assertEquals(fixture.ns(), report.pair());
        assertEquals(List.of(1, 2), report.boards().stream().map(row -> row.entry().board().number()).toList());
        assertTrue(report.boards().stream().allMatch(row -> row.opponents().equals(fixture.ew())));
        assertNotNull(report.result());
        assertTrue(statistics.getPrepareStatementCount() <= 7, "Personal report must use bulk reads: " + statistics.getPrepareStatementCount());
    }

    @Test
    public void readsMovementCardWithAllBoardsAndPlayerProfilesWithoutCallerTransaction() {
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
        List<TournamentNode> card = nodes.getAllMovementsForPlayer(fixture.ns().firstPlayer().id(), fixture.tournamentId());
        assertEquals(2, card.size());
        assertEquals(List.of(1, 2), card.getFirst().boards().stream().sorted().toList());
        assertEquals(List.of(3, 4), card.getLast().boards().stream().sorted().toList());
        assertEquals(fixture.ns(), card.getFirst().ns());
        assertEquals(fixture.ew(), card.getFirst().ew());
        assertEquals(fixture.ew(), card.getLast().ns());
        assertEquals(fixture.ns(), card.getLast().ew());
        assertEquals(1, statistics.getPrepareStatementCount(), "The entire card must be loaded in one query");
    }

    @Test
    public void readsNextAndSpecificMeetingWithAllBoardsWithoutCallerTransaction() {
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
        UUID player = fixture.ns().firstPlayer().id();
        TournamentNode next = nodes.findNextNodeForPlayer(player, fixture.tournamentId()).orElseThrow();
        assertEquals(2, next.round());
        assertEquals(List.of(3, 4), next.boards().stream().sorted().toList());
        assertEquals(2, statistics.getPrepareStatementCount(), "Fetch one meeting with SQL pagination, then its boards");
        statistics.clear();
        TournamentNode byBoard = nodes.findNode(player, fixture.tournamentId(), 3).orElseThrow();
        assertEquals(next.id(), byBoard.id());
        assertEquals(List.of(3, 4), byBoard.boards().stream().sorted().toList());
        assertEquals(fixture.ew(), byBoard.ns());
        assertEquals(fixture.ns(), byBoard.ew());
        assertEquals(2, statistics.getPrepareStatementCount());
    }

    @Test
    public void readsPairsAndPlayerProfilesInOneQuery() {
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
        List<PairDto> result = pairs.filterByIds(List.of(fixture.ns().id(), fixture.ew().id()));
        assertEquals(Set.of(fixture.ns(), fixture.ew()), Set.copyOf(result));
        assertEquals(1, statistics.getPrepareStatementCount());
    }

    @Test
    public void readsBoardEntriesWithCompleteProfilesWithoutNPlusOne() {
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
        int firstBoard = fixture.boardIds().getFirst();
        List<BoardEntryDto> boardEntries = entries.findByBoardId(firstBoard);
        assertEquals(2, boardEntries.size());
        assertEquals(Set.of(fixture.ns(), fixture.ew()), boardEntries.stream().map(BoardEntryDto::ns).collect(Collectors.toSet()));
        assertEquals(Set.of(fixture.ns(), fixture.ew()), boardEntries.stream().map(BoardEntryDto::ew).collect(Collectors.toSet()));
        assertEquals(Set.of(fixture.ns().firstPlayer(), fixture.ew().firstPlayer()),
                boardEntries.stream().map(BoardEntryDto::writer).collect(Collectors.toSet()));
        assertTrue(boardEntries.stream().allMatch(entry -> entry.board().id() == firstBoard && entry.board().number() == 1));
        assertEquals(1, statistics.getPrepareStatementCount());

        statistics.clear();
        List<BoardEntryDto> tournamentEntries = entries.findByTournamentId(fixture.tournamentId());
        assertEquals(Set.of(fixture.entryIds().get(0), fixture.entryIds().get(2)),
                tournamentEntries.stream().map(BoardEntryDto::id).collect(Collectors.toSet()));
        assertTrue(tournamentEntries.stream().allMatch(entry -> entry.ns() != null && entry.ew() != null));
        assertEquals(1, statistics.getPrepareStatementCount(), "Fetch tournament entries and their full graph in one query");

        statistics.clear();
        assertEquals(fixture.entryIds().getLast(), entries.getEntryId(fixture.ns().secondPlayer().id(), fixture.boardIds().getLast()).orElseThrow());
        assertEquals(1, statistics.getPrepareStatementCount());
    }

    @Test
    public void allParticipantsAreReadInBulkWithoutTransactionOrPerPlayerQueries() {
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
        TournamentPlayers result = tournaments.getAllPlayers(fixture.director());
        assertEquals(Set.of(fixture.ns(), fixture.ew()), Set.copyOf(result.pairs()));
        assertTrue(result.playersWithOutPair().isEmpty());
        assertTrue(statistics.getPrepareStatementCount() <= 6,
                "Current tournament, membership IDs and profiles must use bounded bulk queries");
    }

    @Test
    public void participantQueryCountStaysBoundedForManyPairsAndWaitingPlayers() {
        UUID owner = new TransactionTemplate(transactions).execute(status -> {
            UUID td = users.register(new UserDto(null, null, "Судья", "Тестовый", 1d));
            tournaments.createTournament(td, 4, "MP", "Many participants", 2, true);
            List<UUID> players = IntStream.rangeClosed(1, 27)
                    .mapToObj(i -> users.register(new UserDto(null, null, "Игрок" + i, "Тестовый", 3d))).toList();
            for (int i = 0; i < 24; i += 2) {
                tournaments.addPair(td, players.get(i), players.get(i + 1));
            }
            players.subList(24, 27).forEach(id -> tournaments.addPlayer(td, id));
            return td;
        });
        statistics.clear();
        TournamentPlayers participants = tournaments.getAllPlayers(owner);
        assertEquals(13, participants.pairs().size());
        assertEquals(1, participants.playersWithOutPair().size());
        assertTrue(participants.pairs().stream().allMatch(pair -> pair.firstPlayer().name() != null && pair.secondPlayer().name() != null));
        assertTrue(statistics.getPrepareStatementCount() <= 7,
                "Listing 27 participants must use bulk profile queries, not one query per player");
        statistics.clear();
        CurrentTournamentsDto currentTours = tournaments.getCurrentTournaments(owner);
        assertEquals(13, currentTours.directorTournament().players().pairs().size());
        assertEquals(1, currentTours.directorTournament().players().playersWithOutPair().size());
        assertTrue(statistics.getPrepareStatementCount() <= 8, "Current tournaments must load profiles in bulk");
    }

    @Test
    public void recentTournamentsUseCreationTimeIncludeEveryStatusAndLoadOnlySummariesInOneQuery() {
        UUID td = user();
        var ids = new java.util.HashMap<Integer, UUID>();
        for (int minutes : new int[]{90, 59, 20, 5, 1, -60, 10}) {
            tournaments.createTournament(td, null, "MP", "Одинаковое название", null, false);
            UUID id = current.getByTd(td).getUuid();
            ids.put(minutes, id);
            jdbc.update("""
                    UPDATE tournaments SET created_at = (CURRENT_TIMESTAMP AT TIME ZONE 'UTC') - (? * interval '1 minute'),
                        updated_at = CURRENT_TIMESTAMP AT TIME ZONE 'UTC', status = ?, removed = ? WHERE id = ?
                    """, minutes, minutes == 59 ? "FINISHED" : minutes == 20 ? "STARTED" : "CREATED", minutes == 10, id);
        }
        statistics.clear();

        List<TournamentSummaryDto> recent = tournaments.getRecentTournaments();

        assertEquals(1, statistics.getPrepareStatementCount(), "Tournament names must not load directors or participants separately");
        assertEquals(List.of(ids.get(1), ids.get(5), ids.get(20), ids.get(59)), recent.stream()
                .map(thor.bridge_tournament.core.port.dto.tournament.TournamentSummaryDto::id).filter(ids.values()::contains).toList());
    }

    @Test
    public void joiningByUuidKeepsTheChosenTournamentEvenWhenItsDirectorHasCreatedAnotherOne() {
        UUID td = user();
        UUID player = user();
        UUID partner = user();
        UUID latePlayer = user();
        tournaments.createTournament(td, null, "MP", "Первый", null, false);
        UUID first = current.getByTd(td).getUuid();
        tournaments.createTournament(td, null, "MP", "Второй", null, false);
        UUID second = current.getByTd(td).getUuid();

        tournaments.joinTournament(first, player, null);
        assertEquals(List.of(player), tournaments.getRegistrationPlayers(first).playersWithOutPair().stream().map(UserDto::id).toList());
        assertThrows(TournamentParticipationException.class, () -> tournaments.joinTournament(first, player, null));
        assertThrows(DomainValidationException.class, () -> tournaments.joinTournament(first, player, player));
        tournaments.joinTournament(first, player, partner);
        assertTrue(tournaments.getRegistrationPlayers(first).playersWithOutPair().isEmpty());
        assertEquals(1, tournaments.getRegistrationPlayers(first).pairs().size());
        assertThrows(TournamentParticipationException.class, () -> tournaments.joinTournament(first, latePlayer, partner));
        for (UUID member : List.of(player, partner)) assertEquals(first, current.getByPlayerId(member).getUuid());
        assertEquals(second, current.getByTd(td).getUuid());
        assertTrue(tournaments.getRegistrationPlayers(second).pairs().isEmpty());

        jdbc.update("UPDATE tournaments SET status = 'STARTED' WHERE id = ?", first);
        tournaments.joinTournament(first, latePlayer, null);
        jdbc.update("UPDATE tournaments SET status = 'PRELIMINARY_RESULTS' WHERE id = ?", first);
        assertEquals(List.of(latePlayer), tournaments.getRegistrationPlayers(first).playersWithOutPair().stream().map(UserDto::id).toList());
        tournaments.joinTournament(first, user(), null);
        assertEquals(2, tournaments.getRegistrationPlayers(first).pairs().size());

        tournaments.createTournament(td, 4, "MP", "С движением", 2, true);
        UUID moving = current.getByTd(td).getUuid();
        tournaments.joinTournament(moving, player, null);
        jdbc.update("UPDATE tournaments SET status = 'STARTED' WHERE id = ?", moving);
        assertEquals(List.of(player), tournaments.getRegistrationPlayers(moving).playersWithOutPair().stream().map(UserDto::id).toList());
        tournaments.joinTournament(moving, user(), null);
        assertEquals(1, tournaments.getRegistrationPlayers(moving).pairs().size());
        jdbc.update("UPDATE tournaments SET status = 'FINISHED' WHERE id = ?", moving);
        assertThrows(TournamentStateException.class, () -> tournaments.joinTournament(moving, player, partner));
    }

    private UUID user() { return users.register(new UserDto(null, null, "Иван", "Иванов", 5d)); }

    @ParameterizedTest
    @ValueSource(strings = {"IMP", "MP"})
    public void masterPointsReadAllTwelvePairsOutsideTransactionWithoutPerPlayerQueries(String countType) {
        UUID owner = new TransactionTemplate(transactions).execute(status -> {
            UUID td = users.register(new UserDto(null, null, "Судья", "Тестовый", 1d));
            tournaments.createTournament(td, 18, countType, "Master points", null, false);
            for (double category : new double[]{5, 4, 5, 5, 2, 3, 5, 5, 5, 5, 5, 2.5}) {
                UUID first = users.register(new UserDto(null, null, "Игрок", "Первый", category));
                UUID second = users.register(new UserDto(null, null, "Игрок", "Второй", category));
                tournaments.addPair(td, first, second);
            }
            List<PairDto> participants = tournaments.getAllPlayers(td).pairs();
            tournaments.startTournament(td, null);
            tournamentEntries.addTournamentBoardEntryByTd(td, 1, new RawBoardEntry("pass", null, null, 0),
                    participants.get(0).firstPlayer().id(), participants.get(1).firstPlayer().id());
            return td;
        });
        statistics.clear();

        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
        TournamentResultsDto report = results.getResults(owner);

        assertEquals(2, report.ranks().size());
        assertTrue(report.ranks().stream().allMatch(rank -> rank.rank() == 1 && rank.masterPoints() == 3));
        assertTrue(statistics.getPrepareStatementCount() <= 7,
                "Current tournament, entries and all pair profiles must be read with bounded bulk queries");
    }

    private record Fixture(UUID owner, UUID director, UUID tournamentId, PairDto ns, PairDto ew,
                           List<Integer> boardIds, List<UUID> entryIds) {}
}
