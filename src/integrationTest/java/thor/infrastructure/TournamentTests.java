package thor.infrastructure;

import org.springframework.test.context.bean.override.mockito.MockitoBean;
import thor.bridge_tournament.core.port.output.BoardResultSender;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.api.objects.chat.Chat;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.domain.CurrentTournamentManager;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.domain.movement.MovementBodyNode;
import thor.bridge_tournament.core.port.dto.board.RawBoardEntry;
import thor.bridge_tournament.core.port.dto.movement.MovementDto;
import thor.bridge_tournament.core.port.input.*;
import thor.bridge_tournament.core.port.output.repository.*;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.presentation.telegram.handler.AddTournamentPairHandler;
import thor.bridge_tournament.presentation.telegram.handler.AddTournamentPlayerHandler;
import thor.bridge_tournament.presentation.telegram.handler.AddTournamentPairByDirectorHandler;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import javax.sql.DataSource;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ContextConfiguration(classes = thor.bridge_tournament.BridgeTournamentApplication.class)
@Testcontainers
@ActiveProfiles("test")
@ComponentScan(basePackages = {"thor.bridge_tournament.core.service", "thor.bridge_tournament.infrastructure"})
class TournamentTests {
    @MockitoBean
    private BoardResultSender notificationSender;

    @Autowired private TournamentService tournaments;
    @Autowired private UserService users;
    @Autowired private UserIdentityService identities;
    private final Map<String, UUID> userIds = new HashMap<>();
    @Autowired private BoardService boards;
    @Autowired private MovementService movements;
    @Autowired private TournamentBoardEntryService entries;
    @Autowired private CurrentTournamentManager current;
    @Autowired private CurrentTournamentRepository currentRepository;
    @Autowired private BoardRepository boardRepository;
    @Autowired private TournamentNodeRepository nodes;
    @Autowired private EntityManager entityManager;
    @Autowired private TournamentResultService results;
    @Autowired private BoardEntryRepository entryRepository;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private DataSource dataSource;

    @ParameterizedTest
    @ValueSource(strings = {"IMP", "MP"})
    void nonMovingTournamentStartsWithoutScheduleAndAcceptsLateSinglesPairsAndDirectorRegistration(String countType) throws Exception {
        UUID td = registerIdentity(new ExternalIdentity(IdentityProvider.TELEGRAM, UUID.randomUUID().toString()), "free_td_" + countType);
        UUID waiting = user("waiting"), single = user("single"), initiator = user("initiator");
        UUID partner = registerIdentity(new ExternalIdentity(IdentityProvider.TELEGRAM, UUID.randomUUID().toString()), "partner_" + countType);
        UUID extraFirst = registerIdentity(new ExternalIdentity(IdentityProvider.TELEGRAM, UUID.randomUUID().toString()), "extra1_" + countType);
        UUID extraSecond = registerIdentity(new ExternalIdentity(IdentityProvider.TELEGRAM, UUID.randomUUID().toString()), "extra2_" + countType);
        tournaments.createTournament(td, null, countType, "Свободная игра", null, false);
        UUID tournamentId = current.getByTd(td).getUuid();
        tournaments.addPlayer(td, waiting);
        tournaments.startTournament(td);
        entityManager.flush();
        entityManager.clear();
        var tournament = current.getByTd(td);
        assertFalse(tournament.isWithMovement());
        assertNull(tournament.getBoards());
        assertNull(tournament.getRounds());
        assertEquals(TournamentStatus.STARTED, tournament.getStatus());
        assertEquals(List.of(waiting), tournaments.getAllPlayers(td).playersWithOutPair().stream().map(UserDto::id).toList());
        assertTrue(boardRepository.getBoardsForTournament(tournamentId).isEmpty());
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM tournament_nodes WHERE tournament_id = ?", Integer.class, tournamentId));
        var client = mock(TelegramClient.class);
        var singleSession = new AddTournamentPlayerHandler(tournaments, users)
                .handle(message("/joinwithoutpartner"), client, single).orElseThrow();
        assertTrue(singleSession.handleMessage(message("@free_td_" + countType), client));
        var pairSession = new AddTournamentPairHandler(tournaments, users)
                .handle(message("/join"), client, initiator).orElseThrow();
        assertFalse(pairSession.handleMessage(message("@free_td_" + countType), client));
        assertTrue(pairSession.handleMessage(message("@partner_" + countType), client));
        var directorSession = new AddTournamentPairByDirectorHandler(tournaments, users)
                .handle(message("/addtournamentpair"), client, td).orElseThrow();
        assertFalse(directorSession.handleMessage(message("@extra1_" + countType), client));
        assertTrue(directorSession.handleMessage(message("@extra2_" + countType), client));
        entityManager.flush();
        entityManager.clear();
        var participants = tournaments.getAllPlayers(td);
        assertEquals(java.util.Set.of(waiting, single), participants.playersWithOutPair().stream().map(UserDto::id).collect(java.util.stream.Collectors.toSet()));
        assertEquals(2, participants.pairs().size());
        for (UUID player : List.of(waiting, single, initiator, partner, extraFirst, extraSecond)) {
            assertEquals(tournamentId, current.getByPlayerId(player).getUuid());
        }
        assertThrows(DomainValidationException.class, () -> movements.getMovementCard(initiator));
        assertThrows(DomainValidationException.class, () -> movements.getMovementNextRound(initiator));
        assertThrows(DomainValidationException.class, () -> movements.getMovementCardByTd(td, initiator));
        assertThrows(DomainValidationException.class, () -> tournaments.removePlayer(td, waiting));
        tournaments.setPreliminaryResultsStatus(td);
        assertThrows(DomainValidationException.class, () -> tournaments.addPlayer(td, user("lateSingle")));
        assertThrows(DomainValidationException.class, () -> tournaments.addPair(td, user("lateFirst"), user("lateSecond")));
        tournaments.finishTournament(td);
        assertThrows(DomainValidationException.class, () -> tournaments.addPlayer(td, user("afterFinish")));
    }

    @Test
    void movementModeMigrationPreservesLegacyModeAndAllowsNullCountsForNewNonMovingTournaments() {
        UUID td = user("legacyOwner");
        tournaments.createTournament(td, 8, "IMP", "Legacy", 4, true);
        UUID tournamentId = current.getByTd(td).getUuid();
        entityManager.flush();
        jdbc.execute("ALTER TABLE tournaments DROP COLUMN with_movement CASCADE");
        jdbc.execute("ALTER TABLE tournaments ALTER COLUMN boards SET NOT NULL");
        new ResourceDatabasePopulator(new ClassPathResource("db/changelog/changeset/008-tournament-movement-mode.sql")).execute(dataSource);
        entityManager.clear();
        assertTrue(current.getByTd(td).isWithMovement());
        assertEquals(8, current.getByTd(td).getBoards());
        assertEquals(tournamentId, current.getByTd(td).getUuid());
        UUID newId = UUID.randomUUID();
        jdbc.update("INSERT INTO tournaments(id, created_at, updated_at, owner_id) VALUES (?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, ?)", newId, td);
        assertEquals(false, jdbc.queryForObject("SELECT with_movement FROM tournaments WHERE id = ?", Boolean.class, newId));
        assertNull(jdbc.queryForObject("SELECT boards FROM tournaments WHERE id = ?", Integer.class, newId));
        assertNull(jdbc.queryForObject("SELECT rounds FROM tournaments WHERE id = ?", Integer.class, newId));
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update("UPDATE tournaments SET with_movement = TRUE WHERE id = ?", newId));
    }

    @ParameterizedTest
    @ValueSource(strings = {"IMP", "MP"})
    void completeLifecyclePersistsStatusesAndClosesEntriesForPlayersAndDirectors(String countType) {
        UUID td = user("owner"), player = user("north");
        tournaments.createTournament(td, 2, countType, "Lifecycle", 1, true);
        tournaments.addPair(td, player, user("south"));
        tournaments.addPair(td, user("east"), user("west"));
        movements.addMovement(new MovementDto("howell", 1, 2, List.of(new MovementBodyNode(1, 2, 1, 1, 0))));
        UUID tournamentId = current.getByTd(td).getUuid();
        assertThrows(DomainValidationException.class, () -> results.getResults(player));
        assertTrue(results.getResults(td).ranks().isEmpty());
        assertThrows(DomainValidationException.class, () -> tournaments.setPreliminaryResultsStatus(td));
        assertThrows(DomainValidationException.class, () -> tournaments.finishTournament(td));
        assertEquals(TournamentStatus.CREATED, current.getByTd(td).getStatus());
        tournaments.startTournament(td);
        entityManager.flush();
        entityManager.clear();
        assertThrows(DomainValidationException.class, () -> tournaments.startTournament(td));
        assertEquals(1, movements.getMovementCard(player).size(), "Repeated start must not duplicate meetings");
        assertThrows(DomainValidationException.class, () -> tournaments.addPlayer(td, user("lateMovingPlayer")));
        assertThrows(DomainValidationException.class, () -> tournaments.addPair(td, user("lateMovingFirst"), user("lateMovingSecond")));
        assertThrows(DomainValidationException.class, () -> results.getProtocols(player));
        var raw = new RawBoardEntry("4S", "N", "CK", 0);
        var saved = entries.addTournamentBoardEntryForPlayer(player, 1, raw, null);
        tournaments.setPreliminaryResultsStatus(td);
        entityManager.flush();
        entityManager.clear();
        assertEquals(TournamentStatus.PRELIMINARY_RESULTS, results.getResults(player).tournament().status());
        assertEquals(2, results.getProtocols(player).size());
        assertThrows(DomainValidationException.class, () -> tournaments.setPreliminaryResultsStatus(td));
        // Publication must keep correction open until FINISHED.
        assertEquals(saved.entryId(), entries.addTournamentBoardEntryForPlayer(player, 1, raw, null).entryId());
        tournaments.finishTournament(td);
        entityManager.flush();
        entityManager.clear();
        assertEquals(TournamentStatus.FINISHED, current.getByTd(td).getStatus());
        assertEquals(2, results.getResults(player).ranks().size());
        assertEquals(2, results.getProtocols(td).size());
        var meeting = nodes.findNode(player, tournamentId, 1).orElseThrow();
        assertThrows(DomainValidationException.class, () -> entries.addTournamentBoardEntryForPlayer(player, 1, raw, null));
        assertThrows(DomainValidationException.class, () -> entries.addTournamentBoardEntryForPlayer(player, 2, raw, null));
        assertThrows(DomainValidationException.class, () -> entries.addTournamentBoardEntryByTd(td, 1,
                new RawBoardEntry("pass", null, null, 0), meeting.ns().firstPlayer().id(), meeting.ew().firstPlayer().id()));
        assertThrows(DomainValidationException.class, () -> tournaments.finishTournament(td));
        assertEquals(1, entryRepository.findByTournamentId(tournamentId).size());
        assertEquals("4S", entryRepository.findByTournamentId(tournamentId).getFirst().contract());
    }

    @Test
    void removingPairClearsOnlyItsTournamentMembershipAndPreservesOtherCurrentTournament() {
        UUID td = user("owner"), first = user("first"), second = user("second"), waiting = user("waiting");
        tournaments.createTournament(td, 2, "IMP", "Removal", 1, true);
        UUID tournamentId = current.getByTd(td).getUuid();
        tournaments.addPair(td, first, second);
        tournaments.addPlayer(td, waiting);
        UUID otherTd = user("otherOwner");
        tournaments.createTournament(otherTd, 2, "IMP", "Other", 1, true);
        UUID otherId = current.getByTd(otherTd).getUuid();
        tournaments.addPlayer(otherTd, second);
        assertEquals(java.util.Set.of(first, second), tournaments.removePlayer(td, first).stream()
                .map(UserDto::id).collect(java.util.stream.Collectors.toSet()));
        assertTrue(currentRepository.getTournamentIdByPlayer(first).isEmpty());
        assertEquals(otherId, currentRepository.getTournamentIdByPlayer(second).orElseThrow());
        assertEquals(tournamentId, currentRepository.getTournamentIdByPlayer(waiting).orElseThrow());
        assertTrue(tournaments.getAllPlayers(td).pairs().isEmpty());
        assertEquals(List.of(waiting), tournaments.removePlayer(td, waiting).stream().map(UserDto::id).toList());
        assertTrue(currentRepository.getTournamentIdByPlayer(waiting).isEmpty());
        assertThrows(DomainValidationException.class, () -> tournaments.removePlayer(td, first));
    }

    @Test
    void statusMigrationPreservesLegacyStartedFlagAndDefaultsNewTournamentToCreated() {
        UUID first = user("createdOwner"), second = user("startedOwner");
        tournaments.createTournament(first, 2, "IMP", "Created", 1, true);
        tournaments.createTournament(second, 2, "MP", "Started", 1, true);
        UUID firstId = current.getByTd(first).getUuid(), secondId = current.getByTd(second).getUuid();
        entityManager.flush();
        jdbc.execute("ALTER TABLE tournaments DROP COLUMN status CASCADE");
        jdbc.execute("ALTER TABLE tournaments ADD COLUMN started BOOLEAN DEFAULT false");
        jdbc.update("UPDATE tournaments SET started = true WHERE id = ?", secondId);
        new ResourceDatabasePopulator(new ClassPathResource("db/changelog/changeset/007-tournament-status.sql")).execute(dataSource);
        entityManager.clear();
        assertEquals(TournamentStatus.CREATED, current.getByTd(first).getStatus());
        assertEquals(TournamentStatus.STARTED, current.getByTd(second).getStatus());
        assertEquals("Created", results.getResults(first).tournament().name());
        assertEquals(firstId, current.getByTd(first).getUuid());
        UUID defaultId = UUID.randomUUID();
        jdbc.update("INSERT INTO tournaments(id, created_at, updated_at, owner_id, boards) VALUES (?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, ?, 2)", defaultId, first);
        assertEquals("CREATED", jdbc.queryForObject("SELECT status FROM tournaments WHERE id = ?", String.class, defaultId));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM information_schema.columns WHERE table_name = 'tournaments' AND column_name = 'started'", Integer.class));
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update("UPDATE tournaments SET status = 'INVALID' WHERE id = ?", firstId));
    }

    @Test
    void startsTournamentAndAdvancesOnlyAfterAllBoardsOfTheMeetingAreRecorded() throws Exception {
        tournaments.createTournament(user("owner"), 8, "IMP", "Test", 4, true);
        var tournamentId = current.getByTd(user("owner")).getUuid();
        for (int i = 1; i <= 6; i++) {
            tournaments.addPair(user("owner"), user("p" + i + "a"), user("p" + i + "b"));
        }
        movements.addMovement(readHowell6());
        boards.addBoard(20); // Board database IDs must not be confused with board numbers.
        tournaments.startTournament(user("owner"));
        entityManager.flush();
        entityManager.clear();
        assertEquals(TournamentStatus.STARTED, current.getByTd(user("owner")).getStatus());
        assertEquals(IntStream.rangeClosed(1, 8).boxed().toList(), boardRepository.getBoardsForTournament(tournamentId)
                .stream().map(board -> board.number()).sorted().toList());
        assertEquals(4, movements.getMovementCard(user("p1a")).size());
        var first = movements.getMovementNextRound(user("p1a"));
        assertEquals(1, first.movementEntry().round());
        assertEquals(2, first.dealsNotPlayed().size());
        var firstBoard = first.dealsNotPlayed().getFirst();
        var secondBoard = first.dealsNotPlayed().getLast();
        var playerId = user("p1a");
        var firstNode = nodes.findNode(playerId, tournamentId, firstBoard).orElseThrow();
        // A result for the same board at another table must not complete this meeting.
        for (int i = 2; i <= 6; i++) {
            String otherPlayer = "p" + i + "a";
            var otherNode = nodes.findNode(user(otherPlayer), tournamentId, firstBoard).orElseThrow();
            if (!otherNode.id().equals(firstNode.id())) {
                entries.addTournamentBoardEntryForPlayer(user(otherPlayer), firstBoard, new RawBoardEntry("4S", "N", "cK", 1), null);
                break;
            }
        }
        assertEquals(first.dealsNotPlayed(), nodes.getDealsNotPlayed(firstNode.id()));
        entries.addTournamentBoardEntryForPlayer(user("p1a"), firstBoard, new RawBoardEntry("4S", "N", "cK", 0), null);
        var partial = movements.getMovementNextRound(user("p1a"));
        assertEquals(1, partial.movementEntry().round());
        assertEquals(List.of(secondBoard), partial.dealsNotPlayed());
        entries.addTournamentBoardEntryForPlayer(user("p1a"), secondBoard, new RawBoardEntry("3NT", "N", "cK", 0), null);
        assertEquals(2, movements.getMovementNextRound(user("p1a")).movementEntry().round());
        assertTrue(nodes.getDealsNotPlayed(firstNode.id()).isEmpty());
        for (int round = 2; round <= 4; round++) {
            var next = movements.getMovementNextRound(user("p1a"));
            assertEquals(round, next.movementEntry().round());
            for (int board : next.dealsNotPlayed()) {
                entries.addTournamentBoardEntryForPlayer(user("p1a"), board, new RawBoardEntry("pass", null, null, 0), null);
            }
        }
        assertTrue(nodes.findNextNodeForPlayer(playerId, tournamentId).isEmpty());
    }

    @Test
    void startsWithAnOddNumberOfUnpairedPlayers() {
        tournaments.createTournament(user("owner"), 2, "IMP", "Odd players", 1, true);
        for (int i = 1; i <= 5; i++) {
            tournaments.addPlayer(user("owner"), user("p" + i));
            assertEquals(current.getByTd(user("owner")).getUuid(), current.getByPlayerId(user("p" + i)).getUuid());
        }
        movements.addMovement(new MovementDto("howell", 1, 2, List.of(new MovementBodyNode(1, 2, 1, 1, 0))));
        tournaments.startTournament(user("owner"));
        assertEquals(TournamentStatus.STARTED, current.getByTd(user("owner")).getStatus());
        assertEquals(2, tournaments.getAllPlayers(user("owner")).pairs().size());
    }

    @Test
    void switchingPlayerTournamentPreservesDirectorTournamentAndViceVersa() {
        tournaments.createTournament(user("owner"), 2, "IMP", "First", 1, true);
        UUID first = current.getByTd(user("owner")).getUuid();
        tournaments.addPair(user("owner"), user("owner"), user("partner"));
        assertEquals(first, current.getByTd(user("owner")).getUuid());
        assertEquals(first, current.getByPlayerId(user("owner")).getUuid());
        assertEquals(first, current.getByPlayerId(user("partner")).getUuid());
        tournaments.createTournament(user("owner"), 2, "IMP", "Second", 1, true);
        UUID second = current.getByTd(user("owner")).getUuid();
        assertNotEquals(first, second);
        assertEquals(first, current.getByPlayerId(user("owner")).getUuid());
        currentRepository.switchPlayer(second, user("owner"));
        assertEquals(second, current.getByPlayerId(user("owner")).getUuid());
        assertEquals(second, current.getByTd(user("owner")).getUuid());
    }

    private UUID registerIdentity(ExternalIdentity identity, String username) {
        return identities.register(identity, new UserDto(null, username, "Name", "Surname", 5d));
    }

    private UUID user(String label) {
        return userIds.computeIfAbsent(label, name -> users.register(new UserDto(null, name, null, null, 5.0)));
    }

    @Test
    void returnsDirectorProfilesAndActivatesTournamentForNewDirector() {
        UUID owner = users.register(new UserDto(null, "owner", "Анна", "Орлова", 1.0));
        UUID director = users.register(new UserDto(null, null, "Борис", "Иванов", 2.0));
        tournaments.createTournament(owner, 2, "IMP", "Directors", 1, true);
        UUID tournamentId = current.getByTd(owner).getUuid();

        tournaments.addTournamentDirector(owner, director);
        entityManager.flush();
        entityManager.clear();

        assertEquals(tournamentId, current.getByTd(director).getUuid());
        var profiles = tournaments.getTds(director).stream().collect(java.util.stream.Collectors.toMap(UserDto::id, profile -> profile));
        assertEquals(java.util.Set.of(owner, director), profiles.keySet());
        assertEquals("Анна", profiles.get(owner).name());
        assertEquals("Иванов", profiles.get(director).surname());
        assertNull(profiles.get(director).username());
    }

    @Test
    void pairingRegisteredPlayersRemovesOnlyThemFromWaitingListAndDoesNotPairThemAgain() {
        UUID owner = user("owner");
        tournaments.createTournament(owner, 2, "IMP", "Pairs", 1, true);
        var playerIds = IntStream.rangeClosed(1, 4).mapToObj(i -> user("p" + i)).toList();
        playerIds.forEach(playerId -> tournaments.addPlayer(owner, playerId));
        UUID otherOwner = user("otherOwner");
        tournaments.createTournament(otherOwner, 2, "IMP", "Other", 1, true);
        tournaments.addPlayer(otherOwner, playerIds.getFirst());

        tournaments.addPair(owner, playerIds.get(0), playerIds.get(1));
        entityManager.flush();
        entityManager.clear();

        assertEquals(java.util.Set.of(playerIds.get(2), playerIds.get(3)), tournaments.getAllPlayers(owner)
                .playersWithOutPair().stream().map(UserDto::id).collect(java.util.stream.Collectors.toSet()));
        assertEquals(playerIds.getFirst(), tournaments.getAllPlayers(otherOwner).playersWithOutPair().getFirst().id());
        movements.addMovement(new MovementDto("howell", 1, 2, List.of(new MovementBodyNode(1, 2, 1, 1, 0))));
        tournaments.startTournament(owner);

        var participants = tournaments.getAllPlayers(owner);
        assertEquals(2, participants.pairs().size());
        assertTrue(participants.playersWithOutPair().isEmpty());
        assertEquals(java.util.Set.copyOf(playerIds), participants.pairs().stream()
                .flatMap(pair -> java.util.stream.Stream.of(pair.firstPlayer().id(), pair.secondPlayer().id()))
                .collect(java.util.stream.Collectors.toSet()));
    }

    @Test
    void playerCommandsJoinTheNamedDirectorsTournamentWithInitiatorAsFirstPlayer() throws Exception {
        UUID owner = user("owner");
        UUID director = registerIdentity(new ExternalIdentity(IdentityProvider.TELEGRAM, "900000001"), "director");
        UUID initiator = user("initiator");
        UUID partner = registerIdentity(new ExternalIdentity(IdentityProvider.TELEGRAM, "900000002"), "partner");
        tournaments.createTournament(owner, 2, "IMP", "Target tournament", 1, true);
        tournaments.addTournamentDirector(owner, director);
        UUID targetTournament = current.getByTd(director).getUuid();
        tournaments.createTournament(initiator, 2, "IMP", "Initiator's own tournament", 1, true);
        UUID ownTournament = current.getByTd(initiator).getUuid();
        var client = mock(TelegramClient.class);

        var singleSession = new AddTournamentPlayerHandler(tournaments, users)
                .handle(message("/joinwithoutpartner"), client, initiator).orElseThrow();
        assertTrue(singleSession.handleMessage(message("@DIRECTOR"), client));
        assertEquals(targetTournament, current.getByPlayerId(initiator).getUuid());
        assertEquals(ownTournament, current.getByTd(initiator).getUuid());
        assertEquals(List.of(initiator), tournaments.getAllPlayers(owner).playersWithOutPair().stream().map(UserDto::id).toList());

        var pairSession = new AddTournamentPairHandler(tournaments, users)
                .handle(message("/join"), client, initiator).orElseThrow();
        assertFalse(pairSession.handleMessage(message("@director"), client));
        assertTrue(pairSession.handleMessage(message("@partner"), client));
        entityManager.flush();
        entityManager.clear();

        var participants = tournaments.getAllPlayers(owner);
        assertTrue(participants.playersWithOutPair().isEmpty());
        assertEquals(1, participants.pairs().size());
        assertEquals(initiator, participants.pairs().getFirst().firstPlayer().id());
        assertEquals(partner, participants.pairs().getFirst().secondPlayer().id());
        assertEquals(targetTournament, current.getByPlayerId(initiator).getUuid());
        assertEquals(targetTournament, current.getByPlayerId(partner).getUuid());
        assertEquals(ownTournament, current.getByTd(initiator).getUuid());
        assertTrue(tournaments.getAllPlayers(initiator).pairs().isEmpty());
    }

    private Update message(String text) {
        var message = new Message();
        message.setChat(new Chat(100L, "private"));
        message.setFrom(new User(5_000_000_001L, "Initiator", false));
        message.setText(text);
        var update = new Update();
        update.setMessage(message);
        return update;
    }

    private MovementDto readHowell6() throws Exception {
        var json = new ObjectMapper().readTree(Path.of("movements", "howell6.json").toFile());
        List<MovementBodyNode> body = new ArrayList<>();
        for (int i = 0; i < json.get("body").size(); i++) {
            var row = json.get("body").get(i);
            body.add(new MovementBodyNode(row.get(0).asInt(), row.get(1).asInt(), row.get(2).asInt(), i / 3 + 1, i % 3));
        }
        return new MovementDto("howell", 4, 6, body);
    }
}
