package thor.infrastructure;

import org.springframework.test.context.bean.override.mockito.MockitoBean;
import thor.bridge_tournament.core.port.output.BoardResultSender;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.jdbc.core.JdbcTemplate;
import thor.bridge_tournament.BridgeTournamentApplication;
import thor.bridge_tournament.core.domain.CurrentTournamentManager;
import thor.bridge_tournament.core.domain.board.PairSide;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.board.RawBoardEntry;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.input.TournamentBoardEntryService;
import thor.bridge_tournament.core.port.input.TournamentResultService;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.input.UserService;
import thor.bridge_tournament.core.port.output.repository.BoardEntryRepository;
import thor.bridge_tournament.core.port.output.repository.BoardRepository;
import thor.bridge_tournament.core.port.output.repository.TournamentNodeRepository;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

@DataJpaTest(properties = "spring.datasource.url=jdbc:tc:postgresql:15-alpine:///free_tournament_entries")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ContextConfiguration(classes = BridgeTournamentApplication.class)
@ActiveProfiles("test")
@ComponentScan(basePackages = {"thor.bridge_tournament.core.service", "thor.bridge_tournament.infrastructure"})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class FreeTournamentEntryTests {
    @MockitoBean
    private BoardResultSender notificationSender;

    @Autowired private UserService users;
    @Autowired private TournamentService tournaments;
    @Autowired private TournamentBoardEntryService entries;
    @Autowired private TournamentResultService results;
    @Autowired private CurrentTournamentManager current;
    @Autowired private BoardRepository boards;
    @Autowired private BoardEntryRepository records;
    @Autowired private TournamentNodeRepository nodes;
    @Autowired private JdbcTemplate jdbc;
    private final RawBoardEntry raw = new RawBoardEntry("4S", "N", "CK", 0);

    @ParameterizedTest
    @CsvSource({"IMP,NS", "IMP,EW", "MP,NS", "MP,EW"})
    void createsBoardAndMeetingWithChosenSideAndReusesBothForCorrection(String countType, PairSide side) {
        var fixture = fixture(countType);
        var created = entries.addTournamentBoardEntryForPlayer(fixture.player(0), 7, raw, fixture.player(2), side);
        var board = boards.findByTournament(fixture.id(), 7).orElseThrow();
        var node = nodes.findNode(fixture.player(0), fixture.id(), 7).orElseThrow();
        assertEquals("s", board.dealer());
        assertEquals("ALL", board.vulnerable());
        assertEquals(List.of(7), node.boards());
        assertEquals(0, node.round());
        assertEquals(0, node.table());
        var stored = records.findByMeeting(node.id(), board.id()).orElseThrow();
        assertEquals(fixture.player(0), stored.writer().id());
        assertEquals(fixture.own().id(), (side == PairSide.NS ? stored.ns() : stored.ew()).id());
        assertEquals(fixture.opponents().id(), (side == PairSide.NS ? stored.ew() : stored.ns()).id());
        assertEquals(countType.equals("MP") ? 50d : 0d, created.duplicatePoints());
        var correction = entries.addTournamentBoardEntryForPlayer(fixture.player(0), 7,
                new RawBoardEntry("3NT", "W", "H2", 1), fixture.player(3), side);
        assertEquals(created.entryId(), correction.entryId());
        assertEquals(node.id(), nodes.findNode(fixture.player(1), fixture.id(), 7).orElseThrow().id());
        assertEquals(1, boards.getBoardsForTournament(fixture.id()).size());
        assertEquals(1, meetingCount(fixture.id()));
        assertEquals("3NT", records.findByMeeting(node.id(), board.id()).orElseThrow().contract());
        assertEquals(1, results.getProtocols(fixture.td()).getFirst().protocol().size());
        assertEquals(2, results.getResults(fixture.td()).ranks().size());
    }

    @Test
    void rejectsOwnPartnerOutsidersUnpairedPlayersAndMissingSideWithoutCreatingData() {
        var fixture = fixture("IMP");
        UUID waiting = user();
        tournaments.addPlayer(fixture.td(), waiting);
        assertThrows(DomainValidationException.class, () -> entries.addTournamentBoardEntryForPlayer(fixture.player(0), 7, raw, null, PairSide.NS));
        assertThrows(DomainValidationException.class, () -> entries.addTournamentBoardEntryForPlayer(fixture.player(0), 7, raw, fixture.player(2)));
        assertThrows(DomainValidationException.class, () -> entries.addTournamentBoardEntryForPlayer(fixture.player(0), 7, raw, fixture.player(1), PairSide.NS));
        assertThrows(DomainValidationException.class, () -> entries.addTournamentBoardEntryForPlayer(fixture.player(0), 7, raw, user(), PairSide.NS));
        assertThrows(DomainValidationException.class, () -> entries.addTournamentBoardEntryForPlayer(fixture.player(0), 7, raw, waiting, PairSide.NS));
        assertThrows(DomainValidationException.class, () -> entries.addTournamentBoardEntryForPlayer(waiting, 7, raw, fixture.player(2), PairSide.NS));
        assertThrows(DomainValidationException.class, () -> tournaments.getBoardEntryContext(waiting));
        assertTrue(boards.getBoardsForTournament(fixture.id()).isEmpty());
        assertEquals(0, meetingCount(fixture.id()));
    }

    @Test
    void rejectsChangingSidesOrOpponentAndProtectsAuthorsResult() {
        var fixture = fixture("MP");
        var original = entries.addTournamentBoardEntryForPlayer(fixture.player(0), 1, raw, fixture.player(2), PairSide.EW);
        assertThrows(DomainValidationException.class, () -> entries.addTournamentBoardEntryForPlayer(fixture.player(0), 1, raw, fixture.player(2), PairSide.NS));
        assertThrows(DomainValidationException.class, () -> entries.addTournamentBoardEntryForPlayer(fixture.player(0), 1, raw, fixture.player(4), PairSide.EW));
        assertThrows(DomainValidationException.class, () -> entries.addTournamentBoardEntryForPlayer(fixture.player(2), 1, raw, fixture.player(0), PairSide.NS));
        assertThrows(DomainValidationException.class, () -> entries.addTournamentBoardEntryForPlayer(fixture.player(1), 1, raw, fixture.player(3), PairSide.EW));
        assertThrows(DomainValidationException.class, () -> entries.addTournamentBoardEntryForPlayer(fixture.player(4), 1, raw, fixture.player(2), PairSide.NS));
        assertEquals(original.entryId(), records.findByTournamentId(fixture.id()).getFirst().id());
        assertEquals(1, meetingCount(fixture.id()));
        assertEquals(1, records.findByTournamentId(fixture.id()).size());
    }

    @Test
    void failedResultRollsBackNewBoardAndMeetingAndFinishedTournamentCreatesNothing() {
        var fixture = fixture("IMP");
        assertThrows(DomainValidationException.class, () -> entries.addTournamentBoardEntryForPlayer(fixture.player(0), 7,
                new RawBoardEntry("4S", "N", null, 4), fixture.player(2), PairSide.NS));
        assertTrue(boards.getBoardsForTournament(fixture.id()).isEmpty());
        assertEquals(0, meetingCount(fixture.id()));
        tournaments.setPreliminaryResultsStatus(fixture.td());
        tournaments.finishTournament(fixture.td());
        assertThrows(DomainValidationException.class, () -> entries.addTournamentBoardEntryForPlayer(fixture.player(0), 7, raw, fixture.player(2), PairSide.NS));
        assertThrows(DomainValidationException.class, () -> entries.addTournamentBoardEntryByTd(fixture.td(), 7, raw, fixture.player(0), fixture.player(2)));
        assertTrue(boards.getBoardsForTournament(fixture.id()).isEmpty());
        assertEquals(0, meetingCount(fixture.id()));
    }

    @Test
    void directorCanCreateFreeMeetingAndCorrectExistingMeetingWithoutSwappingSides() {
        var fixture = fixture("MP");
        var playerResult = entries.addTournamentBoardEntryForPlayer(fixture.player(0), 1, raw, fixture.player(2), PairSide.EW);
        var corrected = entries.addTournamentBoardEntryByTd(fixture.td(), 1, new RawBoardEntry("pass", null, null, 0),
                fixture.player(1), fixture.player(3));
        assertEquals(playerResult.entryId(), corrected.entryId());
        var node = nodes.findNode(fixture.player(0), fixture.id(), 1).orElseThrow();
        assertEquals(fixture.own().id(), node.ew().id());
        assertEquals(fixture.td(), records.findByTournamentId(fixture.id()).getFirst().writer().id());
        entries.addTournamentBoardEntryByTd(fixture.td(), 2, raw, fixture.player(4), fixture.player(6));
        assertEquals(2, boards.getBoardsForTournament(fixture.id()).size());
        assertEquals(2, meetingCount(fixture.id()));
    }

    @Test
    void concurrentMeetingsShareOneNewBoardAndKeepSeparateResults() throws Exception {
        var fixture = fixture("MP");
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> {
                assertTrue(start.await(10, TimeUnit.SECONDS));
                return entries.addTournamentBoardEntryForPlayer(fixture.player(0), 7, raw, fixture.player(2), PairSide.NS);
            });
            var second = executor.submit(() -> {
                assertTrue(start.await(10, TimeUnit.SECONDS));
                return entries.addTournamentBoardEntryForPlayer(fixture.player(4), 7, raw, fixture.player(6), PairSide.EW);
            });
            start.countDown();
            assertNotEquals(first.get(30, TimeUnit.SECONDS).entryId(), second.get(30, TimeUnit.SECONDS).entryId());
        }
        assertEquals(1, boards.getBoardsForTournament(fixture.id()).size());
        assertEquals(2, meetingCount(fixture.id()));
        assertEquals(2, records.findByTournamentId(fixture.id()).size());
        assertEquals(2, results.getProtocols(fixture.td()).getFirst().protocol().size());
    }

    @Test
    void entryContextUsesPlayersTournamentAndExcludesWholeOwnPairAndWaitingPlayers() {
        var fixture = fixture("IMP");
        UUID waiting = user();
        tournaments.addPlayer(fixture.td(), waiting);
        tournaments.createTournament(fixture.td(), null, "MP", "Other director tournament", null, false);
        var context = tournaments.getBoardEntryContext(fixture.player(0));
        assertFalse(context.withMovement());
        assertEquals(java.util.Set.copyOf(fixture.players().subList(2, 8)), context.opponents().stream().map(UserDto::id)
                .collect(java.util.stream.Collectors.toSet()));
        var saved = entries.addTournamentBoardEntryForPlayer(fixture.player(0), 1, raw, fixture.player(2), PairSide.NS);
        assertEquals(saved.entryId(), records.findByTournamentId(fixture.id()).getFirst().id());
    }

    private Fixture fixture(String countType) {
        UUID td = user();
        tournaments.createTournament(td, null, countType, "Free entries", null, false);
        UUID id = current.getByTd(td).getUuid();
        var players = IntStream.range(0, 8).mapToObj(i -> user()).toList();
        for (int i = 0; i < 8; i += 2) tournaments.addPair(td, players.get(i), players.get(i + 1));
        var pairs = tournaments.getAllPlayers(td).pairs();
        PairDto own = pairs.stream().filter(pair -> pair.firstPlayer().id().equals(players.get(0))).findFirst().orElseThrow();
        PairDto opponents = pairs.stream().filter(pair -> pair.firstPlayer().id().equals(players.get(2))).findFirst().orElseThrow();
        tournaments.startTournament(td);
        return new Fixture(td, id, players, own, opponents);
    }

    private UUID user() {
        return users.register(new UserDto(null, null, "Игрок", "Тест", 5d));
    }

    private int meetingCount(UUID tournamentId) {
        return jdbc.queryForObject("SELECT count(*) FROM tournament_nodes WHERE tournament_id = ?", Integer.class, tournamentId);
    }

    private record Fixture(UUID td, UUID id, List<UUID> players, PairDto own, PairDto opponents) {
        UUID player(int index) { return players.get(index); }
    }
}
