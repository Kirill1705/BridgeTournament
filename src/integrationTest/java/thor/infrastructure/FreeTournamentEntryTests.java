package thor.infrastructure;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.mockito.ArgumentCaptor;
import thor.bridge_tournament.core.domain.CurrentTournamentManager;
import thor.bridge_tournament.core.domain.settings.SettingKey;
import thor.bridge_tournament.core.domain.movement.MovementBodyNode;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.domain.tournament.TournamentNode;
import thor.bridge_tournament.core.domain.board.PairSide;
import thor.bridge_tournament.core.domain.board.BoardEntryStatus;
import thor.bridge_tournament.core.port.dto.board.BoardEntryConfirmationOutcome;
import thor.bridge_tournament.core.exception.BoardEntryStateException;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.exception.TournamentEntryConflictException;
import thor.bridge_tournament.core.exception.TournamentParticipationException;
import thor.bridge_tournament.core.exception.TournamentStateException;
import thor.bridge_tournament.core.exception.TournamentSelectionChangedException;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.board.RawBoardEntry;
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.board.PairBoardResult;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentEntryConflictDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentEntryContextDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentPlayers;
import thor.bridge_tournament.core.port.dto.movement.MovementDto;
import thor.bridge_tournament.core.port.dto.tournament_result.PairTournamentResultDto;
import thor.bridge_tournament.core.port.input.TournamentBoardEntryService;
import thor.bridge_tournament.core.port.input.TournamentResultService;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.input.UserService;
import thor.bridge_tournament.core.port.input.UserSettingsService;
import thor.bridge_tournament.core.port.input.MovementService;
import thor.bridge_tournament.core.port.input.BoardEntryConfirmationService;
import thor.bridge_tournament.core.port.output.BoardResultSender;
import thor.bridge_tournament.core.port.output.TransactionalManager;
import thor.bridge_tournament.core.port.output.repository.BoardEntryRepository;
import thor.bridge_tournament.core.port.output.repository.BoardRepository;
import thor.bridge_tournament.core.port.output.repository.TournamentNodeRepository;

import java.util.List;
import java.util.Collection;
import java.util.ArrayList;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@InfrastructureTest(properties = "spring.datasource.url=jdbc:tc:postgresql:15-alpine:///free_tournament_entries")
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
public class FreeTournamentEntryTests {
    @ParameterizedTest
    @ValueSource(strings = {"IMP", "MP"})
    public void resultAndWholeTournamentProtocolsAreOrderedByDescendingDuplicatePoints(String countType) {
        FreeTournamentEntryTests.Fixture fixture = fixture(countType);
        PairBoardResult low = entries.addTournamentBoardEntryForPlayer(fixture.player(0), 1,
                new RawBoardEntry("4S", "N", "cK", -1), fixture.player(2), PairSide.NS);
        PairBoardResult high = entries.addTournamentBoardEntryForPlayer(fixture.player(4), 1,
                new RawBoardEntry("4S", "N", "cK", 1), fixture.player(6), PairSide.NS);
        Map<BoardEntryDto, Double> protocol = results.getProtocols(fixture.td()).getFirst().protocol();
        assertEquals(List.of(high.entryId(), low.entryId()), protocol.keySet().stream().map(entry -> entry.id()).toList());
        assertEquals(List.copyOf(protocol.keySet()), List.copyOf(high.protocol().keySet()));
        List<Double> points = List.copyOf(protocol.values());
        assertTrue(points.getFirst() > points.getLast());
    }

    @Autowired private UserService users;
    @Autowired private TournamentService tournaments;
    @Autowired private TournamentBoardEntryService entries;
    @Autowired private thor.bridge_tournament.core.port.input.TournamentEntryOptionsService options;
    @Autowired private TournamentResultService results;
    @Autowired private CurrentTournamentManager current;
    @Autowired private BoardRepository boards;
    @Autowired private BoardEntryRepository records;
    @Autowired private TournamentNodeRepository nodes;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserSettingsService settings;
    @Autowired private MovementService movements;
    @Autowired private BoardResultSender sender;
    @Autowired private TransactionalManager transactions;
    @Autowired private BoardEntryConfirmationService confirmations;
    private final RawBoardEntry raw = new RawBoardEntry("4S", "N", "CK", 0);

    @ParameterizedTest
    @CsvSource({"true,false", "false,false", "false,true"})
    public void locallyRegisteredPartnerRemainsAnOrdinaryPlayerOnlyWithinTheirOriginalTournament(boolean moving, boolean started) {
        UUID td = user();
        UUID phoneOwner = user();
        tournaments.createTournament(td, moving ? 2 : null, "IMP", "Один телефон на пару", moving ? 1 : null, moving);
        UUID tournamentId = current.getByTd(td).getUuid();
        if (started) tournaments.startTournament(td);
        tournaments.addPlayer(td, phoneOwner);
        UUID partnerId = tournaments.registerPartnerAndJoin(tournamentId, phoneOwner,
                new UserDto(null, null, "Иван", "Локальныйпартнёр", 2d));
        UserDto partner = current.getUserRepository().getById(partnerId);
        assertFalse(partner.externallyAvailable());
        assertEquals(tournamentId, partner.scopeTournamentId());
        assertNull(jdbc.queryForObject("SELECT registration_provider FROM users WHERE id = ?", String.class, partnerId));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM external_accounts WHERE user_id = ?", Integer.class, partnerId));
        assertTrue(tournaments.getAllPlayers(td).playersWithOutPair().isEmpty());
        assertEquals(Set.of(phoneOwner, partnerId), Set.of(tournaments.getAllPlayers(td).pairs().getFirst().firstPlayer().id(),
                tournaments.getAllPlayers(td).pairs().getFirst().secondPlayer().id()));
        assertTrue(users.findBySurname(partner.surname()).stream().noneMatch(player -> player.id().equals(partnerId)));
        assertTrue(users.findBySurname(partner.surname(), tournamentId).stream().anyMatch(player -> player.id().equals(partnerId)));
        users.register(new UserDto(partnerId, null, "Пётр", partner.surname(), 3d));
        assertFalse(current.getUserRepository().getById(partnerId).externallyAvailable());

        tournaments.leaveTournament(phoneOwner);
        tournaments.joinTournament(tournamentId, phoneOwner, partnerId);
        FreeTournamentEntryTests.Fixture other = fixture("IMP");
        assertTrue(users.findBySurname(partner.surname(), other.id()).stream().noneMatch(player -> player.id().equals(partnerId)));
        assertThrows(TournamentParticipationException.class, () -> tournaments.joinTournament(other.id(), phoneOwner, partnerId));
        assertThrows(TournamentParticipationException.class, () -> tournaments.addPair(other.td(), phoneOwner, partnerId));
        assertThrows(TournamentParticipationException.class, () -> tournaments.addPlayer(other.td(), partnerId));
        assertThrows(TournamentParticipationException.class, () -> tournaments.changePlayer(other.td(), other.player(0), partnerId));
        assertThrows(TournamentParticipationException.class, () -> tournaments.addTournamentDirector(other.td(), partnerId));
        assertThrows(TournamentParticipationException.class, () -> tournaments.createTournament(partnerId, null, "IMP", "Чужой", null, false));
        assertEquals(tournamentId, current.getByPlayerId(partnerId).getUuid());
        if (!moving) {
            if (!started) tournaments.startTournament(td);
            UUID opponent = user();
            tournaments.addPair(td, opponent, user());
            PairBoardResult entry = entries.addTournamentBoardEntryForPlayer(phoneOwner, 1, raw, opponent, PairSide.NS);
            assertEquals(BoardEntryStatus.APPROVED, entry.status());
            assertTrue(List.of(entry.entry().ns(), entry.entry().ew()).stream()
                    .anyMatch(pair -> pair.firstPlayer().id().equals(partnerId) || pair.secondPlayer().id().equals(partnerId)));
            assertEquals(2, results.getResults(td).ranks().size());
        }
    }

    @Test
    public void failedPairRegistrationRollsBackTheNewPartnerAndClosedTournamentsCreateNoProfiles() {
        FreeTournamentEntryTests.Fixture fixture = fixture("IMP");
        var profile = new UserDto(null, null, "Иван", "Несозданный", 2d);
        int usersBefore = jdbc.queryForObject("SELECT count(*) FROM users", Integer.class);
        assertThrows(TournamentParticipationException.class,
                () -> tournaments.registerPartnerAndJoin(fixture.id(), fixture.player(0), profile));
        assertEquals(usersBefore, jdbc.queryForObject("SELECT count(*) FROM users", Integer.class));
        assertTrue(users.findBySurname(profile.surname(), fixture.id()).isEmpty());
        tournaments.setPreliminaryResultsStatus(fixture.td());
        tournaments.finishTournament(fixture.td());
        assertThrows(TournamentStateException.class,
                () -> tournaments.registerPartnerAndJoin(fixture.id(), fixture.player(0), profile));
        assertEquals(usersBefore, jdbc.queryForObject("SELECT count(*) FROM users", Integer.class));
    }

    @Test
    public void directorRegistersTwoTemporaryPlayersOnlyForTheSelectedTournament() {
        UUID td = user();
        tournaments.createTournament(td, "IMP", "Пара без Telegram");
        UUID tournamentId = current.getByTd(td).getUuid();
        var first = new UserDto(null, null, "Иван", "ПервыйБезТелефона", null);
        var second = new UserDto(null, null, "Пётр", "ВторойБезТелефона", 2d);

        tournaments.addPairWithRegistration(td, tournamentId, first, second);

        PairDto pair = tournaments.getAllPlayers(td).pairs().getFirst();
        assertEquals(first.surname(), pair.firstPlayer().surname());
        assertEquals(second.surname(), pair.secondPlayer().surname());
        assertNotEquals(pair.firstPlayer().id(), pair.secondPlayer().id());
        for (UserDto player : List.of(pair.firstPlayer(), pair.secondPlayer())) {
            assertEquals(tournamentId, player.scopeTournamentId());
            assertFalse(player.externallyAvailable());
            assertEquals(tournamentId, current.getByPlayerId(player.id()).getUuid());
            assertTrue(users.findBySurname(player.surname()).isEmpty());
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM external_accounts WHERE user_id = ?", Integer.class, player.id()));
        }
    }

    @Test
    public void directorRegistrationDoesNotLeaveAProfileIfTheOtherPlayerIsAlreadyPaired() {
        Fixture fixture = fixture("IMP");
        var temporary = new UserDto(null, null, "Иван", "ЗаписьОтменена", 2d);
        UserDto alreadyPaired = current.getUserRepository().getById(fixture.player(0));
        int usersBefore = jdbc.queryForObject("SELECT count(*) FROM users", Integer.class);

        assertThrows(TournamentParticipationException.class,
                () -> tournaments.addPairWithRegistration(fixture.td(), fixture.id(), temporary, alreadyPaired));
        assertEquals(usersBefore, jdbc.queryForObject("SELECT count(*) FROM users", Integer.class));
        assertTrue(users.findBySurname(temporary.surname(), fixture.id()).isEmpty());
    }

    @Test
    public void directorRegistrationIsRejectedIfTheSelectedTournamentHasChangedOrFinished() {
        Fixture fixture = fixture("IMP");
        UserDto first = new UserDto(null, null, "Иван", "Первый", null);
        UserDto second = new UserDto(null, null, "Пётр", "Второй", null);
        int usersBefore = jdbc.queryForObject("SELECT count(*) FROM users", Integer.class);
        assertThrows(TournamentSelectionChangedException.class,
                () -> tournaments.addPairWithRegistration(fixture.td(), UUID.randomUUID(), first, second));
        tournaments.setPreliminaryResultsStatus(fixture.td());
        tournaments.finishTournament(fixture.td());
        assertThrows(TournamentStateException.class,
                () -> tournaments.addPairWithRegistration(fixture.td(), fixture.id(), first, second));
        assertEquals(usersBefore, jdbc.queryForObject("SELECT count(*) FROM users", Integer.class));
    }

    @ParameterizedTest
    @CsvSource({"true,false", "false,false", "false,true"})
    public void singleRegistrationImmediatelyFindsPartnerAndNotifiesBothAfterCommit(boolean moving, boolean started) {
        UUID td = user();
        UUID first = users.register(new UserDto(null, null, "Иван", "Иванов", 3d));
        UUID second = users.register(new UserDto(null, null, "Пётр", "Петров", 3d));
        tournaments.createTournament(td, moving ? 2 : null, "MP", "Поиск партнёра", moving ? 1 : null, moving);
        UUID tournamentId = current.getByTd(td).getUuid();
        if (started) tournaments.startTournament(td);
        tournaments.addPlayer(td, first);
        clearInvocations(sender);
        assertThrows(IllegalStateException.class, () -> transactions.executeTransactional(() -> {
            tournaments.joinTournament(tournamentId, second, null);
            verifyNoInteractions(sender);
            throw new IllegalStateException("Rollback pairing");
        }));
        assertEquals(List.of(first), tournaments.getAllPlayers(td).playersWithOutPair().stream().map(UserDto::id).toList());
        assertTrue(tournaments.getAllPlayers(td).pairs().isEmpty());
        verifyNoInteractions(sender);
        doThrow(new IllegalStateException("Blocked bot")).when(sender).sendMessage(eq(first), anyString());

        tournaments.joinTournament(tournamentId, second, null);

        TournamentPlayers participants = tournaments.getAllPlayers(td);
        assertTrue(participants.playersWithOutPair().isEmpty());
        assertEquals(1, participants.pairs().size());
        assertEquals(Set.of(first, second), Set.of(participants.pairs().getFirst().firstPlayer().id(), participants.pairs().getFirst().secondPlayer().id()));
        verify(sender).sendMessage(first, "В турнире «Поиск партнёра» найден партнёр: Петров Пётр.");
        verify(sender).sendMessage(second, "В турнире «Поиск партнёра» найден партнёр: Иванов Иван.");
        assertEquals(tournamentId, current.getByPlayerId(first).getUuid());
        assertEquals(tournamentId, current.getByPlayerId(second).getUuid());
        assertThrows(TournamentParticipationException.class, () -> tournaments.addPlayer(td, first));
        assertEquals(1, tournaments.getAllPlayers(td).pairs().size());
    }

    @Test
    public void concurrentSingleRegistrationsFormDisjointPairs() throws Exception {
        UUID td = user();
        tournaments.createTournament(td, null, "MP", "Параллельная запись", null, false);
        UUID tournamentId = current.getByTd(td).getUuid();
        List<UUID> players = IntStream.range(0, 4).mapToObj(_ -> user()).toList();
        var start = new CountDownLatch(1);
        try (ExecutorService executor = Executors.newFixedThreadPool(4)) {
            List<Future<Object>> tasks = players.stream().map(player -> executor.submit(() -> {
                assertTrue(start.await(5, TimeUnit.SECONDS));
                if (players.indexOf(player) % 2 == 0) tournaments.addPlayer(td, player);
                else tournaments.joinTournament(tournamentId, player, null);
                return null;
            })).toList();
            start.countDown();
            for (Future<Object> task : tasks) task.get(15, TimeUnit.SECONDS);
        }
        TournamentPlayers participants = tournaments.getAllPlayers(td);
        assertTrue(participants.playersWithOutPair().isEmpty());
        assertEquals(2, participants.pairs().size());
        assertEquals(Set.copyOf(players), participants.pairs().stream()
                .flatMap(pair -> java.util.stream.Stream.of(pair.firstPlayer().id(), pair.secondPlayer().id()))
                .collect(java.util.stream.Collectors.toSet()));
    }

    @ParameterizedTest
    @CsvSource({"STARTED,IMP", "PRELIMINARY_RESULTS,MP"})
    public void leavingKeepsRecordedResultsAndOwnDraftsButDeletesDraftsAwaitingDepartingOpponents(TournamentStatus status, String countType) {
        FreeTournamentEntryTests.Fixture fixture = fixture(countType);
        PairBoardResult approved = entries.addTournamentBoardEntryByTd(fixture.td(), 1, raw, fixture.player(0), fixture.player(2));
        settings.setSetting(fixture.player(0), SettingKey.REQUEST_RESULT_CONFIRMATION.name(), "true");
        settings.setSetting(fixture.player(1), SettingKey.REQUEST_RESULT_CONFIRMATION.name(), "true");
        settings.setSetting(fixture.player(2), SettingKey.REQUEST_RESULT_CONFIRMATION.name(), "true");
        settings.setSetting(fixture.player(6), SettingKey.REQUEST_RESULT_CONFIRMATION.name(), "true");
        PairBoardResult cancelled = entries.addTournamentBoardEntryForPlayer(fixture.player(2), 2, raw, fixture.player(0), PairSide.NS);
        PairBoardResult ownDraft = entries.addTournamentBoardEntryForPlayer(fixture.player(0), 3, raw, fixture.player(2), PairSide.NS);
        PairBoardResult unrelated = entries.addTournamentBoardEntryForPlayer(fixture.player(4), 4, raw, fixture.player(6), PairSide.NS);
        UUID otherTd = user();
        tournaments.createTournament(otherTd, null, "MP", "Другой турнир", null, false);
        UUID otherTournament = current.getByTd(otherTd).getUuid();
        tournaments.addPlayer(otherTd, fixture.player(1));
        tournaments.addTournamentDirector(fixture.td(), fixture.player(0));
        if (status == TournamentStatus.PRELIMINARY_RESULTS) tournaments.setPreliminaryResultsStatus(fixture.td());
        List<PairTournamentResultDto> ranksBefore = results.getRanks(fixture.td());

        assertEquals(Set.of(fixture.player(0), fixture.player(1)), tournaments.leaveTournament(fixture.player(0)).stream()
                .map(UserDto::id).collect(java.util.stream.Collectors.toSet()));

        assertEquals(3, tournaments.getAllPlayers(fixture.td()).pairs().size());
        assertTrue(current.getCurrentTournamentRepository().getTournamentIdByPlayer(fixture.player(0)).isEmpty());
        assertEquals(otherTournament, current.getByPlayerId(fixture.player(1)).getUuid());
        assertEquals(fixture.id(), current.getByTd(fixture.player(0)).getUuid());
        assertEquals(ranksBefore, results.getRanks(fixture.td()));
        assertEquals(List.of(approved.entryId()), results.getProtocols(fixture.td()).stream()
                .flatMap(protocol -> protocol.protocol().keySet().stream()).map(entry -> entry.id()).toList());
        assertTrue(transactions.executeTransactional(() -> records.findByIdForUpdate(cancelled.entryId())).isEmpty());
        assertEquals(true, jdbc.queryForObject("SELECT removed FROM board_entries WHERE id = ?", Boolean.class, cancelled.entryId()));
        assertEquals(BoardEntryConfirmationOutcome.ALREADY_PROCESSED,
                confirmations.confirm(fixture.player(0), cancelled.entryId(), cancelled.revision()));
        assertEquals(BoardEntryStatus.DRAFT,
                transactions.executeTransactional(() -> records.findByIdForUpdate(unrelated.entryId())).orElseThrow().status());
        assertEquals(BoardEntryConfirmationOutcome.APPROVED,
                confirmations.confirm(fixture.player(2), ownDraft.entryId(), ownDraft.revision()));
        assertEquals(4, jdbc.queryForObject("SELECT count(*) FROM tournament_nodes WHERE tournament_id = ?", Integer.class, fixture.id()));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void statusNotificationsFollowPreferencesCommitAndActualParticipantsInBothTournamentModes(boolean withMovement) throws Exception {
        UUID td = user();
        List<UUID> players = IntStream.range(0, 4).mapToObj(_ -> user()).toList();
        UUID waiting = user();
        tournaments.createTournament(td, withMovement ? 2 : null, "MP", "Рассылка", withMovement ? 1 : null, withMovement);
        tournaments.addPair(td, players.get(0), players.get(1));
        tournaments.addPair(td, players.get(2), players.get(3));
        tournaments.addPlayer(td, waiting);
        settings.setSetting(players.get(0), SettingKey.NOTIFY_TOURNAMENT_STATUS.name(), "false");
        settings.setSetting(players.get(1), SettingKey.NOTIFY_OWN_BOARD_RESULTS.name(), "false");
        settings.setSetting(players.get(2), SettingKey.REQUEST_RESULT_CONFIRMATION.name(), "true");
        if (withMovement) {
            movements.addMovement(new MovementDto("howell", 1, 2, List.of(new MovementBodyNode(1, 2, 1, 1, 0))));
        }
        var recipients = new ArrayList<>(players.subList(1, 4));
        if (!withMovement) {
            recipients.add(waiting);
        }
        clearInvocations(sender);
        tournaments.startTournament(td);
        expectStatusMessage(recipients, "начался", "/boards");
        assertThrows(TournamentStateException.class, () -> tournaments.startTournament(td));
        verifyNoInteractions(sender);
        var start = new CountDownLatch(1);
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            List<Future<Boolean>> calls = IntStream.range(0, 2).mapToObj(_ -> executor.submit(() -> {
                assertTrue(start.await(10, TimeUnit.SECONDS));
                try {
                    tournaments.setPreliminaryResultsStatus(td);
                    return true;
                } catch (TournamentStateException expected) {
                    return false;
                }
            })).toList();
            start.countDown();
            int successful = 0;
            for (Future<Boolean> call : calls) {
                if (call.get(30, TimeUnit.SECONDS)) {
                    successful++;
                }
            }
            assertEquals(1, successful);
        }
        expectStatusMessage(recipients, "предварительные результаты", "/tournamentresults");
        assertThrows(IllegalStateException.class, () -> transactions.executeTransactional(() -> {
            tournaments.finishTournament(td);
            throw new IllegalStateException("rollback");
        }));
        assertEquals(TournamentStatus.PRELIMINARY_RESULTS, current.getByTd(td).getStatus());
        verifyNoInteractions(sender);
        tournaments.finishTournament(td);
        expectStatusMessage(recipients, "Ввод и коррекция результатов завершены");
        assertThrows(TournamentStateException.class, () -> tournaments.finishTournament(td));
        verifyNoInteractions(sender);
    }

    private void expectStatusMessage(List<UUID> recipients, String... fragments) {
        ArgumentCaptor<String> text = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(sender).sendMessage(argThat((Collection<UUID> selected) -> Set.copyOf(selected).equals(Set.copyOf(recipients))), text.capture());
        for (String fragment : fragments) {
            assertTrue(text.getValue().contains(fragment));
        }
        verifyNoMoreInteractions(sender);
        clearInvocations(sender);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    public void directorReplacesConflictingMeetingsOnlyAfterConfirmationAndFreesFormerOpponents(int conflictCount) {
        FreeTournamentEntryTests.Fixture fixture = fixture("MP");
        PairBoardResult original = entries.addTournamentBoardEntryForPlayer(fixture.player(0), 1, raw, fixture.player(2), PairSide.EW);
        if (conflictCount == 2) {
            entries.addTournamentBoardEntryForPlayer(fixture.player(4), 1, raw, fixture.player(6), PairSide.NS);
        }
        assertThrows(BoardEntryStateException.class, () -> entries.addTournamentBoardEntryForPlayer(
                fixture.player(0), 1, raw, fixture.player(4), PairSide.NS));
        TournamentEntryConflictException conflict = assertThrows(TournamentEntryConflictException.class, () -> entries.addTournamentBoardEntryByTd(
                fixture.td(), 1, raw, fixture.player(0), fixture.player(4)));
        assertEquals(conflictCount, conflict.getConflicts().size());
        assertEquals(original.entryId(), conflict.getConflicts().getFirst().entry().id());
        assertEquals(fixture.player(0), conflict.getConflicts().getFirst().entry().writer().id());
        assertEquals(fixture.opponents().id(), conflict.getConflicts().getFirst().ns().id());
        assertEquals(fixture.own().id(), conflict.getConflicts().getFirst().ew().id());
        assertEquals(1, conflict.getBoardNumber());
        assertEquals(conflictCount, records.findByTournamentId(fixture.id()).size());
        PairBoardResult replacement = entries.addTournamentBoardEntryByTd(fixture.td(), 1, raw,
                fixture.player(0), fixture.player(4), conflict.getConflicts());
        assertNotEquals(original.entryId(), replacement.entryId());
        assertEquals(fixture.td(), replacement.entry().writer().id());
        assertEquals(fixture.own().id(), replacement.entry().ns().id());
        assertEquals(1, records.findByTournamentId(fixture.id()).size());
        assertEquals(1, nodes.findByBoardNumber(fixture.id(), 1).size());
        for (TournamentEntryConflictDto removed : conflict.getConflicts()) {
            assertEquals(true, jdbc.queryForObject("SELECT removed FROM board_entries WHERE id = ?", Boolean.class, removed.entry().id()));
        }
        assertTrue(nodes.findNode(fixture.player(2), fixture.id(), 1).isEmpty());
        assertTrue(nodes.findNode(fixture.player(6), fixture.id(), 1).isEmpty());
        entries.addTournamentBoardEntryForPlayer(fixture.player(2), 1, raw, fixture.player(6), PairSide.NS);
        assertEquals(2, results.getProtocols(fixture.td()).getFirst().protocol().size());
    }

    @Test
    public void changedConflictRequiresFreshConfirmationAndInvalidReplacementRollsBackDeletions() {
        FreeTournamentEntryTests.Fixture fixture = fixture("IMP");
        PairBoardResult original = entries.addTournamentBoardEntryForPlayer(fixture.player(0), 1, raw, fixture.player(2), PairSide.NS);
        TournamentEntryConflictException old = assertThrows(TournamentEntryConflictException.class, () -> entries.addTournamentBoardEntryByTd(
                fixture.td(), 1, raw, fixture.player(0), fixture.player(4)));
        PairBoardResult updated = entries.addTournamentBoardEntryForPlayer(fixture.player(0), 1,
                new RawBoardEntry("3NT", "W", "H2", -1), fixture.player(2), PairSide.NS);
        TournamentEntryConflictException fresh = assertThrows(TournamentEntryConflictException.class, () -> entries.addTournamentBoardEntryByTd(
                fixture.td(), 1, raw, fixture.player(0), fixture.player(4), old.getConflicts()));
        assertEquals(updated.revision(), fresh.getConflicts().getFirst().entry().revision());
        assertThrows(DomainValidationException.class, () -> entries.addTournamentBoardEntryByTd(fixture.td(), 1,
                new RawBoardEntry("4S", "N", "CK", 4), fixture.player(0), fixture.player(4), fresh.getConflicts()));
        assertEquals(original.entryId(), records.findByTournamentId(fixture.id()).getFirst().id());
        assertEquals("3NT", records.findByTournamentId(fixture.id()).getFirst().contract());
        assertEquals(1, nodes.findByBoardNumber(fixture.id(), 1).size());
        assertTrue(nodes.findNode(fixture.player(4), fixture.id(), 1).isEmpty());
        assertTrue(records.findLastSubmission(fixture.td()).isEmpty());
        tournaments.setPreliminaryResultsStatus(fixture.td());
        tournaments.finishTournament(fixture.td());
        assertThrows(TournamentStateException.class, () -> entries.addTournamentBoardEntryByTd(
                fixture.td(), 1, raw, fixture.player(0), fixture.player(4), fresh.getConflicts()));
        assertEquals(original.entryId(), records.findByTournamentId(fixture.id()).getFirst().id());
    }

    @Test
    public void availablePairsExcludeBothSidesOfPlayedBoardsAndPreserveRejectedMeetings() {
        FreeTournamentEntryTests.Fixture fixture = fixture("MP");
        assertEquals(3, options.getAvailableOpponents(fixture.player(0), 1).size());
        assertEquals(4, options.getAvailablePairsByTd(fixture.td(), 1, null).size());
        PairBoardResult written = entries.addTournamentBoardEntryForPlayer(fixture.player(4), 1, raw, fixture.player(6), PairSide.NS);
        assertEquals(1, options.getAvailableOpponents(fixture.player(0), 1).size());
        assertTrue(options.getAvailableOpponents(fixture.player(4), 1).isEmpty());
        assertEquals(4, options.getAvailablePairsByTd(fixture.td(), 1, null).size());
        assertEquals(3, options.getAvailablePairsByTd(fixture.td(), 1, fixture.player(0)).size());
        assertTrue(options.getAvailablePairsByTd(fixture.td(), 1, fixture.player(4)).stream()
                .anyMatch(pair -> pair.firstPlayer().id().equals(fixture.player(6))));
        PairBoardResult corrected = entries.addTournamentBoardEntryByTd(fixture.td(), 1,
                new RawBoardEntry("pass", null, null, 0), fixture.player(4), fixture.player(6));
        assertEquals(written.entryId(), corrected.entryId());
        assertEquals(3, options.getAvailableOpponents(fixture.player(0), 2).size());
        records.softDelete(written.entryId());
        // Rejection permits resubmission with the same opponents, not a different meeting.
        List<PairDto> afterRejection = options.getAvailableOpponents(fixture.player(4), 1);
        assertEquals(1, afterRejection.size());
        assertTrue(List.of(afterRejection.getFirst().firstPlayer().id(), afterRejection.getFirst().secondPlayer().id())
                .contains(fixture.player(6)));
        assertEquals(1, options.getAvailableOpponents(fixture.player(0), 1).size());
        assertEquals(4, options.getAvailablePairsByTd(fixture.td(), 1, null).size());
        assertThrows(DomainValidationException.class, () -> options.getAvailableOpponents(fixture.player(0), 0));
    }

    @ParameterizedTest
    @CsvSource({"IMP,NS", "IMP,EW", "MP,NS", "MP,EW"})
    public void createsBoardAndMeetingWithChosenSideAndReusesBothForCorrection(String countType, PairSide side) {
        FreeTournamentEntryTests.Fixture fixture = fixture(countType);
        PairBoardResult created = entries.addTournamentBoardEntryForPlayer(fixture.player(0), 7, raw, fixture.player(2), side);
        BoardDto board = boards.findByTournament(fixture.id(), 7).orElseThrow();
        TournamentNode node = nodes.findNode(fixture.player(0), fixture.id(), 7).orElseThrow();
        assertEquals("s", board.dealer());
        assertEquals("ALL", board.vulnerable());
        assertEquals(List.of(7), node.boards());
        assertEquals(0, node.round());
        assertEquals(0, node.table());
        BoardEntryDto stored = records.findByMeeting(node.id(), board.id()).orElseThrow();
        assertEquals(fixture.player(0), stored.writer().id());
        assertEquals(fixture.own().id(), (side == PairSide.NS ? stored.ns() : stored.ew()).id());
        assertEquals(fixture.opponents().id(), (side == PairSide.NS ? stored.ew() : stored.ns()).id());
        assertEquals(countType.equals("MP") ? 50d : 0d, created.duplicatePoints());
        PairBoardResult correction = entries.addTournamentBoardEntryForPlayer(fixture.player(0), 7,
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
    public void rejectsOwnPartnerOutsidersUnpairedPlayersAndMissingSideWithoutCreatingData() {
        FreeTournamentEntryTests.Fixture fixture = fixture("IMP");
        UUID waiting = user();
        tournaments.addPlayer(fixture.td(), waiting);
        assertThrows(DomainValidationException.class, () -> entries.addTournamentBoardEntryForPlayer(fixture.player(0), 7, raw, null, PairSide.NS));
        assertThrows(DomainValidationException.class, () -> entries.addTournamentBoardEntryForPlayer(fixture.player(0), 7, raw, fixture.player(2)));
        assertThrows(DomainValidationException.class, () -> entries.addTournamentBoardEntryForPlayer(fixture.player(0), 7, raw, fixture.player(1), PairSide.NS));
        assertThrows(TournamentParticipationException.class, () -> entries.addTournamentBoardEntryForPlayer(fixture.player(0), 7, raw, user(), PairSide.NS));
        assertThrows(TournamentParticipationException.class, () -> entries.addTournamentBoardEntryForPlayer(fixture.player(0), 7, raw, waiting, PairSide.NS));
        assertThrows(TournamentParticipationException.class, () -> entries.addTournamentBoardEntryForPlayer(waiting, 7, raw, fixture.player(2), PairSide.NS));
        assertThrows(TournamentParticipationException.class, () -> tournaments.getBoardEntryContext(waiting));
        assertTrue(boards.getBoardsForTournament(fixture.id()).isEmpty());
        assertEquals(0, meetingCount(fixture.id()));
    }

    @Test
    public void rejectsChangingSidesOrOpponentAndProtectsAuthorsResult() {
        FreeTournamentEntryTests.Fixture fixture = fixture("MP");
        PairBoardResult original = entries.addTournamentBoardEntryForPlayer(fixture.player(0), 1, raw, fixture.player(2), PairSide.EW);
        assertThrows(BoardEntryStateException.class, () -> entries.addTournamentBoardEntryForPlayer(fixture.player(0), 1, raw, fixture.player(2), PairSide.NS));
        assertThrows(BoardEntryStateException.class, () -> entries.addTournamentBoardEntryForPlayer(fixture.player(0), 1, raw, fixture.player(4), PairSide.EW));
        assertThrows(BoardEntryStateException.class, () -> entries.addTournamentBoardEntryForPlayer(fixture.player(2), 1, raw, fixture.player(0), PairSide.NS));
        assertThrows(BoardEntryStateException.class, () -> entries.addTournamentBoardEntryForPlayer(fixture.player(1), 1, raw, fixture.player(3), PairSide.EW));
        assertThrows(BoardEntryStateException.class, () -> entries.addTournamentBoardEntryForPlayer(fixture.player(4), 1, raw, fixture.player(2), PairSide.NS));
        assertEquals(original.entryId(), records.findByTournamentId(fixture.id()).getFirst().id());
        assertEquals(1, meetingCount(fixture.id()));
        assertEquals(1, records.findByTournamentId(fixture.id()).size());
    }

    @Test
    public void failedResultRollsBackNewBoardAndMeetingAndFinishedTournamentCreatesNothing() {
        FreeTournamentEntryTests.Fixture fixture = fixture("IMP");
        assertThrows(DomainValidationException.class, () -> entries.addTournamentBoardEntryForPlayer(fixture.player(0), 7,
                new RawBoardEntry("4S", "N", null, 4), fixture.player(2), PairSide.NS));
        assertTrue(boards.getBoardsForTournament(fixture.id()).isEmpty());
        assertEquals(0, meetingCount(fixture.id()));
        tournaments.setPreliminaryResultsStatus(fixture.td());
        tournaments.finishTournament(fixture.td());
        assertThrows(TournamentStateException.class, () -> entries.addTournamentBoardEntryForPlayer(fixture.player(0), 7, raw, fixture.player(2), PairSide.NS));
        assertThrows(TournamentStateException.class, () -> entries.addTournamentBoardEntryByTd(fixture.td(), 7, raw, fixture.player(0), fixture.player(2)));
        assertTrue(boards.getBoardsForTournament(fixture.id()).isEmpty());
        assertEquals(0, meetingCount(fixture.id()));
    }

    @Test
    public void directorCanCreateFreeMeetingAndCorrectExistingMeetingWithoutSwappingSides() {
        FreeTournamentEntryTests.Fixture fixture = fixture("MP");
        PairBoardResult playerResult = entries.addTournamentBoardEntryForPlayer(fixture.player(0), 1, raw, fixture.player(2), PairSide.EW);
        PairBoardResult corrected = entries.addTournamentBoardEntryByTd(fixture.td(), 1, new RawBoardEntry("pass", null, null, 0),
                fixture.player(1), fixture.player(3));
        assertEquals(playerResult.entryId(), corrected.entryId());
        TournamentNode node = nodes.findNode(fixture.player(0), fixture.id(), 1).orElseThrow();
        assertEquals(fixture.own().id(), node.ew().id());
        assertEquals(fixture.td(), records.findByTournamentId(fixture.id()).getFirst().writer().id());
        entries.addTournamentBoardEntryByTd(fixture.td(), 2, raw, fixture.player(4), fixture.player(6));
        assertEquals(2, boards.getBoardsForTournament(fixture.id()).size());
        assertEquals(2, meetingCount(fixture.id()));
    }

    @Test
    public void concurrentMeetingsShareOneNewBoardAndKeepSeparateResults() throws Exception {
        FreeTournamentEntryTests.Fixture fixture = fixture("MP");
        var start = new CountDownLatch(1);
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<PairBoardResult> first = executor.submit(() -> {
                assertTrue(start.await(10, TimeUnit.SECONDS));
                return entries.addTournamentBoardEntryForPlayer(fixture.player(0), 7, raw, fixture.player(2), PairSide.NS);
            });
            Future<PairBoardResult> second = executor.submit(() -> {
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
    public void entryContextUsesPlayersTournamentAndExcludesWholeOwnPairAndWaitingPlayers() {
        FreeTournamentEntryTests.Fixture fixture = fixture("IMP");
        UUID waiting = user();
        tournaments.addPlayer(fixture.td(), waiting);
        tournaments.createTournament(fixture.td(), null, "MP", "Other director tournament", null, false);
        TournamentEntryContextDto context = tournaments.getBoardEntryContext(fixture.player(0));
        assertFalse(context.withMovement());
        assertEquals(java.util.Set.copyOf(fixture.players().subList(2, 8)), context.opponents().stream().map(UserDto::id)
                .collect(java.util.stream.Collectors.toSet()));
        PairBoardResult saved = entries.addTournamentBoardEntryForPlayer(fixture.player(0), 1, raw, fixture.player(2), PairSide.NS);
        assertEquals(saved.entryId(), records.findByTournamentId(fixture.id()).getFirst().id());
    }

    private Fixture fixture(String countType) {
        UUID td = user();
        tournaments.createTournament(td, null, countType, "Free entries", null, false);
        UUID id = current.getByTd(td).getUuid();
        List<UUID> players = IntStream.range(0, 8).mapToObj(i -> user()).toList();
        for (int i = 0; i < 8; i += 2) tournaments.addPair(td, players.get(i), players.get(i + 1));
        List<PairDto> pairs = tournaments.getAllPlayers(td).pairs();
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
        public UUID player(int index) { return players.get(index); }
    }
}
