package thor.infrastructure;

import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.ParameterizedTest;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.api.objects.chat.Chat;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.domain.CurrentTournamentManager;
import thor.bridge_tournament.core.exception.TournamentAccessException;
import thor.bridge_tournament.core.exception.BoardEntryStateException;
import thor.bridge_tournament.core.exception.TournamentParticipationException;
import thor.bridge_tournament.core.exception.TournamentStateException;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.domain.tournament.Tournament;
import thor.bridge_tournament.core.domain.tournament.TournamentNode;
import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.domain.movement.MovementBodyNode;
import thor.bridge_tournament.core.port.dto.board.RawBoardEntry;
import thor.bridge_tournament.core.port.dto.board.PairBoardResult;
import thor.bridge_tournament.core.port.dto.movement.MovementDto;
import thor.bridge_tournament.core.port.input.*;
import thor.bridge_tournament.core.port.output.repository.*;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentPlayers;
import thor.bridge_tournament.presentation.telegram.handler.AddTournamentPairHandler;
import thor.bridge_tournament.presentation.telegram.handler.AddTournamentPlayerHandler;
import thor.bridge_tournament.presentation.telegram.handler.AddTournamentPairByDirectorHandler;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.util.HashMap;
import java.util.Map;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

@InfrastructureTest
public class TournamentTests {
    @Autowired private TournamentService tournaments;
    @Autowired private UserService users;
    @Autowired private UserIdentityService identities;
    private final Map<String, UUID> userIds = new HashMap<>();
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

    @ParameterizedTest
    @ValueSource(strings = {"IMP", "MP"})
    public void nonMovingTournamentStartsWithoutScheduleAndAcceptsLateSinglesPairsAndDirectorRegistration(String countType) throws Exception {
        UUID td = registerIdentity(new ExternalIdentity(IdentityProvider.TELEGRAM, UUID.randomUUID().toString()), "free_td_" + countType);
        UUID waiting = user("waiting");
        UUID single = user("single");
        UUID initiator = user("initiator");
        UUID partner = registerIdentity(new ExternalIdentity(IdentityProvider.TELEGRAM, UUID.randomUUID().toString()), "partner_" + countType);
        UUID extraFirst = registerIdentity(new ExternalIdentity(IdentityProvider.TELEGRAM, UUID.randomUUID().toString()), "extra1_" + countType);
        UUID extraSecond = registerIdentity(new ExternalIdentity(IdentityProvider.TELEGRAM, UUID.randomUUID().toString()), "extra2_" + countType);
        tournaments.createTournament(td, null, countType, "Свободная игра", null, false);
        UUID tournamentId = current.getByTd(td).getUuid();
        tournaments.addPlayer(td, waiting);
        tournaments.startTournament(td);
        entityManager.flush();
        entityManager.clear();
        Tournament tournament = current.getByTd(td);
        assertFalse(tournament.hasSchedule());
        assertNull(tournament.getBoards());
        assertNull(tournament.getRounds());
        assertEquals(TournamentStatus.STARTED, tournament.getStatus());
        assertEquals(List.of(waiting), tournaments.getAllPlayers(td).playersWithOutPair().stream().map(UserDto::id).toList());
        assertTrue(boardRepository.getBoardsForTournament(tournamentId).isEmpty());
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM tournament_nodes WHERE tournament_id = ?", Integer.class, tournamentId));
        TelegramClient client = mock(TelegramClient.class);
        UserSession singleSession = new AddTournamentPlayerHandler(tournaments, users)
                .handle(message("/joinwithoutpartner"), client, single).orElseThrow();
        assertTrue(singleSession.handleMessage(message("@free_td_" + countType), client));
        UserSession pairSession = new AddTournamentPairHandler(tournaments, users)
                .handle(message("/join"), client, initiator).orElseThrow();
        assertFalse(pairSession.handleMessage(message("@free_td_" + countType), client));
        assertTrue(pairSession.handleMessage(message("@partner_" + countType), client));
        UserSession directorSession = new AddTournamentPairByDirectorHandler(tournaments, users)
                .handle(message("/addtournamentpair"), client, td).orElseThrow();
        assertFalse(directorSession.handleMessage(message("@extra1_" + countType), client));
        assertTrue(directorSession.handleMessage(message("@extra2_" + countType), client));
        entityManager.flush();
        entityManager.clear();
        TournamentPlayers participants = tournaments.getAllPlayers(td);
        assertTrue(participants.playersWithOutPair().isEmpty());
        assertEquals(3, participants.pairs().size());
        for (UUID player : List.of(waiting, single, initiator, partner, extraFirst, extraSecond)) {
            assertEquals(tournamentId, current.getByPlayerId(player).getUuid());
        }
        assertTrue(movements.getMovementCard(initiator).isEmpty());
        assertThrows(BoardEntryStateException.class, () -> movements.getMovementNextRound(initiator));
        assertTrue(movements.getMovementCardByTd(td, initiator).isEmpty());
        UUID anotherDirector = user("anotherDirector");
        tournaments.addTournamentDirector(td, anotherDirector);
        entityManager.flush();
        entityManager.clear();
        assertEquals(tournamentId, current.getByTd(anotherDirector).getUuid());
        assertEquals(java.util.Set.of(td, anotherDirector), tournaments.getTds(td).stream()
                .map(UserDto::id).collect(java.util.stream.Collectors.toSet()));
        assertEquals(java.util.Set.of(waiting, single), tournaments.removePlayer(anotherDirector, waiting).stream()
                .map(UserDto::id).collect(java.util.stream.Collectors.toSet()));
        assertTrue(currentRepository.getTournamentIdByPlayer(waiting).isEmpty());
        PairBoardResult saved = entries.addTournamentBoardEntryForPlayer(initiator, 1,
                new RawBoardEntry("pass", null, null, 0), extraFirst,
                thor.bridge_tournament.core.domain.board.PairSide.NS);
        assertEquals(java.util.Set.of(initiator, partner), tournaments.removePlayer(anotherDirector, initiator).stream()
                .map(UserDto::id).collect(java.util.stream.Collectors.toSet()));
        assertTrue(currentRepository.getTournamentIdByPlayer(initiator).isEmpty());
        assertTrue(currentRepository.getTournamentIdByPlayer(partner).isEmpty());
        assertEquals(List.of(saved.entryId()), entryRepository.findByTournamentId(tournamentId).stream()
                .map(thor.bridge_tournament.core.port.dto.board.BoardEntryDto::id).toList());
        assertEquals(tournamentId, currentRepository.getTournamentIdByPlayer(extraFirst).orElseThrow());
        tournaments.setPreliminaryResultsStatus(td);
        tournaments.addTournamentDirector(td, user("lateDirector"));
        assertThrows(TournamentParticipationException.class, () -> tournaments.removePlayer(anotherDirector, single));
        tournaments.addPlayer(td, user("lateSingle"));
        tournaments.addPair(td, user("lateFirst"), user("lateSecond"));
        tournaments.removePlayer(td, user("lateFirst"));
        tournaments.joinTournament(tournamentId, user("selfJoin"), null);
        UserSession selfJoin = new AddTournamentPlayerHandler(tournaments, users)
                .handle(message("/joinwithoutpartner"), client, user("selfJoinByUsername")).orElseThrow();
        assertTrue(selfJoin.handleMessage(message("@free_td_" + countType), client));
        assertEquals(tournamentId, currentRepository.getTournamentIdByPlayer(user("selfJoinByUsername")).orElseThrow());
        tournaments.finishTournament(td);
        assertThrows(TournamentStateException.class, () -> tournaments.addPlayer(td, user("afterFinish")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"IMP", "MP"})
    public void completeLifecycleClosesPlayerEntryAndAllowsOnlyExistingDirectorCorrections(String countType) {
        UUID td = user("owner");
        UUID player = user("north");
        tournaments.createTournament(td, 2, countType, "Lifecycle", 1, true);
        tournaments.addPair(td, player, user("south"));
        tournaments.addPair(td, user("east"), user("west"));
        movements.addMovement(new MovementDto("howell", 1, 2, List.of(new MovementBodyNode(1, 2, 1, 1, 0))));
        UUID tournamentId = current.getByTd(td).getUuid();
        assertThrows(TournamentAccessException.class, () -> results.getResults(player));
        assertTrue(results.getResults(td).ranks().isEmpty());
        assertThrows(TournamentStateException.class, () -> tournaments.setPreliminaryResultsStatus(td));
        assertThrows(TournamentStateException.class, () -> tournaments.finishTournament(td));
        assertEquals(TournamentStatus.CREATED, current.getByTd(td).getStatus());
        tournaments.startTournament(td);
        entityManager.flush();
        entityManager.clear();
        assertThrows(TournamentStateException.class, () -> tournaments.startTournament(td));
        assertEquals(1, movements.getMovementCard(player).size(), "Repeated start must not duplicate meetings");
        tournaments.addPlayer(td, user("lateMovingPlayer"));
        tournaments.addPair(td, user("lateMovingFirst"), user("lateMovingSecond"));
        tournaments.addTournamentDirector(td, user("lateMovingDirector"));
        tournaments.removePlayer(td, user("lateMovingFirst"));
        tournaments.joinTournament(tournamentId, user("selfMovingJoin"), null);
        assertThrows(TournamentAccessException.class, () -> results.getProtocols(player));
        var raw = new RawBoardEntry("4S", "N", "CK", 0);
        PairBoardResult saved = entries.addTournamentBoardEntryForPlayer(player, 1, raw, null);
        tournaments.setPreliminaryResultsStatus(td);
        entityManager.flush();
        entityManager.clear();
        assertEquals(TournamentStatus.PRELIMINARY_RESULTS, results.getResults(player).tournament().status());
        assertEquals(2, results.getProtocols(player).size());
        assertThrows(TournamentStateException.class, () -> tournaments.setPreliminaryResultsStatus(td));
        tournaments.addPair(td, user("preliminaryFirst"), user("preliminarySecond"));
        tournaments.addTournamentDirector(td, user("preliminaryDirector"));
        tournaments.removePlayer(td, user("preliminaryFirst"));
        assertEquals(1, movements.getMovementCard(player).size(), "Editing participants must not rebuild movement");
        // Publication must keep correction open until FINISHED.
        assertEquals(saved.entryId(), entries.addTournamentBoardEntryForPlayer(player, 1, raw, null).entryId());
        tournaments.finishTournament(td);
        entityManager.flush();
        entityManager.clear();
        assertEquals(TournamentStatus.FINISHED, current.getByTd(td).getStatus());
        assertEquals(2, results.getResults(player).ranks().size());
        assertEquals(2, results.getProtocols(td).size());
        TournamentNode meeting = nodes.findNode(player, tournamentId, 1).orElseThrow();
        assertThrows(TournamentStateException.class, () -> entries.addTournamentBoardEntryForPlayer(player, 1, raw, null));
        assertThrows(TournamentStateException.class, () -> entries.addTournamentBoardEntryForPlayer(player, 2, raw, null));
        assertThrows(TournamentStateException.class, () -> entries.addTournamentBoardEntryByTd(td, 2,
                new RawBoardEntry("pass", null, null, 0), meeting.ns().firstPlayer().id(), meeting.ew().firstPlayer().id()));
        assertEquals(saved.entryId(), entries.addTournamentBoardEntryByTd(td, 1,
                new RawBoardEntry("pass", null, null, 0), meeting.ns().firstPlayer().id(), meeting.ew().firstPlayer().id()).entryId());
        assertThrows(TournamentStateException.class, () -> movements.withdrawBoard(td, player, 1));
        assertThrows(TournamentStateException.class, () -> tournaments.finishTournament(td));
        assertEquals(1, entryRepository.findByTournamentId(tournamentId).size());
        assertEquals("pass", entryRepository.findByTournamentId(tournamentId).getFirst().contract().toLowerCase(java.util.Locale.ROOT));
    }

    @Test
    public void removingPairClearsOnlyItsTournamentMembershipAndPreservesOtherCurrentTournament() {
        UUID td = user("owner");
        UUID first = user("first");
        UUID second = user("second");
        UUID waiting = user("waiting");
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
        assertThrows(TournamentParticipationException.class, () -> tournaments.removePlayer(td, first));
    }

    @Test
    public void startsWithAnOddNumberOfUnpairedPlayers() {
        tournaments.createTournament(user("owner"), 2, "IMP", "Odd players", 1, true);
        for (int i = 1; i <= 5; i++) {
            tournaments.addPlayer(user("owner"), user("p" + i));
            assertEquals(current.getByTd(user("owner")).getUuid(), current.getByPlayerId(user("p" + i)).getUuid());
        }
        movements.addMovement(new MovementDto("howell", 1, 2, List.of(new MovementBodyNode(1, 2, 1, 1, 0))));
        tournaments.startTournament(user("owner"));
        assertEquals(TournamentStatus.STARTED, current.getByTd(user("owner")).getStatus());
        assertEquals(2, tournaments.getAllPlayers(user("owner")).pairs().size());
        long excluded = IntStream.rangeClosed(1, 5).mapToObj(i -> currentRepository.getTournamentIdByPlayer(user("p" + i)))
                .filter(java.util.Optional::isEmpty).count();
        assertEquals(1, excluded, "Excluded waiting player must not retain a stale current-tournament pointer");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void waitingPlayerCanLeaveCreatedTournamentWithoutLosingDirectorRole(boolean moving) {
        UUID td = user("owner");
        tournaments.createTournament(td, moving ? 2 : null, "IMP", "Выход", moving ? 1 : null, moving);
        UUID tournamentId = current.getByTd(td).getUuid();
        tournaments.addPlayer(td, td);
        assertEquals(List.of(td), tournaments.leaveTournament(td).stream().map(UserDto::id).toList());
        assertTrue(tournaments.getAllPlayers(td).playersWithOutPair().isEmpty());
        assertTrue(currentRepository.getTournamentIdByPlayer(td).isEmpty());
        assertEquals(tournamentId, current.getByTd(td).getUuid());
    }

    @Test
    public void switchingTournamentsClearsOnlyTheConflictingBindingAndPreservesMembership() {
        UUID actor = user("owner");
        UUID otherDirector = user("director");
        tournaments.createTournament(actor, "IMP", "First");
        UUID first = current.getByTd(actor).getUuid();
        tournaments.joinTournament(first, actor, user("partner"));
        assertEquals(first, current.getByTd(actor).getUuid());
        assertEquals(first, current.getByPlayerId(actor).getUuid());

        tournaments.createTournament(otherDirector, "IMP", "Second");
        UUID second = current.getByTd(otherDirector).getUuid();
        tournaments.joinTournament(second, actor, null);
        assertTrue(currentRepository.getTournamentIdByTd(actor).isEmpty());
        assertEquals(second, current.getByPlayerId(actor).getUuid());
        assertTrue(current.getTournamentRepository().getById(first).tds().contains(actor));
        assertTrue(current.getTournamentRepository().getAllPlayerIds(first).contains(actor));

        tournaments.addTournamentDirector(otherDirector, actor);
        assertEquals(second, current.getByTd(actor).getUuid());
        assertEquals(second, current.getByPlayerId(actor).getUuid());
        assertTrue(tournaments.restorePlayerBinding(first, actor));
        assertEquals(first, current.getByPlayerId(actor).getUuid());
        assertTrue(currentRepository.getTournamentIdByTd(actor).isEmpty());

        tournaments.addTournamentDirector(otherDirector, actor);
        assertEquals(second, current.getByTd(actor).getUuid());
        assertTrue(currentRepository.getTournamentIdByPlayer(actor).isEmpty());
        assertTrue(current.getTournamentRepository().getAllPlayerIds(first).contains(actor));
    }

    private UUID registerIdentity(ExternalIdentity identity, String username) {
        return identities.register(identity, new UserDto(null, username, "Name", "Surname", 5d));
    }

    private UUID user(String label) {
        return userIds.computeIfAbsent(label, name -> users.register(new UserDto(null, name, "Имя", "Фамилия", 5.0)));
    }

    @Test
    public void returnsDirectorProfilesAndActivatesTournamentForNewDirector() {
        UUID owner = users.register(new UserDto(null, "owner", "Анна", "Орлова", 1.0));
        UUID director = users.register(new UserDto(null, null, "Борис", "Иванов", 2.0));
        tournaments.createTournament(owner, 2, "IMP", "Directors", 1, true);
        UUID tournamentId = current.getByTd(owner).getUuid();

        tournaments.addTournamentDirector(owner, director);
        entityManager.flush();
        entityManager.clear();

        assertEquals(tournamentId, current.getByTd(director).getUuid());
        Map<UUID, UserDto> profiles = tournaments.getTds(director).stream().collect(java.util.stream.Collectors.toMap(UserDto::id, profile -> profile));
        assertEquals(java.util.Set.of(owner, director), profiles.keySet());
        assertEquals("Анна", profiles.get(owner).name());
        assertEquals("Иванов", profiles.get(director).surname());
        assertNull(profiles.get(director).username());
    }

    @Test
    public void explicitPairRemovesWaitingPlayerOnlyFromTargetTournamentAndStartKeepsPairs() {
        UUID owner = user("owner");
        tournaments.createTournament(owner, 2, "IMP", "Pairs", 1, true);
        List<UUID> playerIds = IntStream.rangeClosed(1, 4).mapToObj(i -> user("p" + i)).toList();
        tournaments.addPlayer(owner, playerIds.getFirst());
        tournaments.addPair(owner, playerIds.get(2), playerIds.get(3));
        UUID otherOwner = user("otherOwner");
        tournaments.createTournament(otherOwner, 2, "IMP", "Other", 1, true);
        tournaments.addPlayer(otherOwner, playerIds.getFirst());

        tournaments.addPair(owner, playerIds.get(0), playerIds.get(1));
        entityManager.flush();
        entityManager.clear();

        assertTrue(tournaments.getAllPlayers(owner).playersWithOutPair().isEmpty());
        assertEquals(playerIds.getFirst(), tournaments.getAllPlayers(otherOwner).playersWithOutPair().getFirst().id());
        movements.addMovement(new MovementDto("howell", 1, 2, List.of(new MovementBodyNode(1, 2, 1, 1, 0))));
        tournaments.startTournament(owner);

        TournamentPlayers participants = tournaments.getAllPlayers(owner);
        assertEquals(2, participants.pairs().size());
        assertTrue(participants.playersWithOutPair().isEmpty());
        assertEquals(java.util.Set.copyOf(playerIds), participants.pairs().stream()
                .flatMap(pair -> java.util.stream.Stream.of(pair.firstPlayer().id(), pair.secondPlayer().id()))
                .collect(java.util.stream.Collectors.toSet()));
    }

    @Test
    public void playerCommandsJoinTheNamedDirectorsTournamentWithInitiatorAsFirstPlayer() throws Exception {
        UUID owner = user("owner");
        UUID director = registerIdentity(new ExternalIdentity(IdentityProvider.TELEGRAM, "900000001"), "director");
        UUID initiator = user("initiator");
        UUID partner = registerIdentity(new ExternalIdentity(IdentityProvider.TELEGRAM, "900000002"), "partner");
        tournaments.createTournament(owner, 2, "IMP", "Target tournament", 1, true);
        tournaments.addTournamentDirector(owner, director);
        UUID targetTournament = current.getByTd(director).getUuid();
        tournaments.createTournament(initiator, 2, "IMP", "Initiator's own tournament", 1, true);
        UUID ownTournament = current.getByTd(initiator).getUuid();
        TelegramClient client = mock(TelegramClient.class);

        UserSession singleSession = new AddTournamentPlayerHandler(tournaments, users)
                .handle(message("/joinwithoutpartner"), client, initiator).orElseThrow();
        assertTrue(singleSession.handleMessage(message("@DIRECTOR"), client));
        assertEquals(targetTournament, current.getByPlayerId(initiator).getUuid());
        assertTrue(currentRepository.getTournamentIdByTd(initiator).isEmpty());
        assertEquals(List.of(initiator), tournaments.getAllPlayers(owner).playersWithOutPair().stream().map(UserDto::id).toList());

        UserSession pairSession = new AddTournamentPairHandler(tournaments, users)
                .handle(message("/join"), client, initiator).orElseThrow();
        assertFalse(pairSession.handleMessage(message("@director"), client));
        assertTrue(pairSession.handleMessage(message("@partner"), client));
        entityManager.flush();
        entityManager.clear();

        TournamentPlayers participants = tournaments.getAllPlayers(owner);
        assertTrue(participants.playersWithOutPair().isEmpty());
        assertEquals(1, participants.pairs().size());
        assertEquals(initiator, participants.pairs().getFirst().firstPlayer().id());
        assertEquals(partner, participants.pairs().getFirst().secondPlayer().id());
        assertEquals(targetTournament, current.getByPlayerId(initiator).getUuid());
        assertEquals(targetTournament, current.getByPlayerId(partner).getUuid());
        assertTrue(currentRepository.getTournamentIdByTd(initiator).isEmpty());
        assertTrue(current.getTournamentRepository().getById(ownTournament).tds().contains(initiator));
        assertTrue(current.getTournamentRepository().getAllPairs(ownTournament).isEmpty());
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

}
