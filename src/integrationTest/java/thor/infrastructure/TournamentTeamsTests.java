package thor.infrastructure;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import thor.bridge_tournament.core.domain.CurrentTournamentManager;
import thor.bridge_tournament.core.domain.board.PairSide;
import thor.bridge_tournament.core.domain.settings.SettingKey;
import thor.bridge_tournament.core.domain.settings.TournamentSettings;
import thor.bridge_tournament.core.domain.tournament.CountType;
import thor.bridge_tournament.core.domain.tournament.MovementType;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.exception.TeamMembershipException;
import thor.bridge_tournament.core.exception.TournamentAccessException;
import thor.bridge_tournament.core.exception.TournamentModeException;
import thor.bridge_tournament.core.exception.TournamentStateException;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.board.BoardEntryConfirmationOutcome;
import thor.bridge_tournament.core.port.dto.board.PairBoardResult;
import thor.bridge_tournament.core.port.dto.board.RawBoardEntry;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.dto.movement.PairMovementEntryDto;
import thor.bridge_tournament.core.port.dto.tournament.TeamTournamentStartDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentTeamDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TeamBoardProtocolDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TeamTournamentReportDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentProtocolDto;
import thor.bridge_tournament.core.port.input.BoardEntryConfirmationService;
import thor.bridge_tournament.core.port.input.BoardProtocolService;
import thor.bridge_tournament.core.port.input.MovementService;
import thor.bridge_tournament.core.port.input.TournamentBoardEntryService;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.input.TournamentSettingsService;
import thor.bridge_tournament.core.port.input.TournamentTeamService;
import thor.bridge_tournament.core.port.input.TournamentTeamService.Role;
import thor.bridge_tournament.core.port.input.UserService;
import thor.bridge_tournament.core.port.input.UserSettingsService;
import thor.bridge_tournament.core.port.output.BoardResultSender;
import thor.bridge_tournament.core.port.output.TransactionalManager;
import thor.bridge_tournament.core.port.output.repository.MovementRepository;
import thor.bridge_tournament.core.port.output.repository.TournamentNodeRepository;
import thor.bridge_tournament.core.mapping.MovementMapper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@InfrastructureTest
public class TournamentTeamsTests {
    @Autowired private CurrentTournamentManager current;
    @Autowired private TournamentService tournaments;
    @Autowired private TournamentSettingsService settings;
    @Autowired private TournamentTeamService teams;
    @Autowired private MovementService movements;
    @Autowired private MovementRepository templates;
    @Autowired private TournamentNodeRepository nodes;
    @Autowired private UserService users;
    @Autowired private TournamentBoardEntryService entries;
    @Autowired private BoardProtocolService boardProtocols;
    @Autowired private BoardEntryConfirmationService confirmations;
    @Autowired private UserSettingsService userSettings;
    @Autowired private BoardResultSender sender;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private TransactionalManager transactions;
    private List<UUID> committedUsers;
    private UUID committedTournament;

    @Test
    public void directorMustConfirmBothCurrentTeamsBeforeReplacingThem() {
        UUID judge = user();
        UUID tournament = create(judge, false);
        List<PairDto> pairs = pairs(judge, 4);
        PairDto first = pairs.get(0);
        PairDto second = pairs.get(1);
        PairDto third = pairs.get(2);
        PairDto fourth = pairs.get(3);
        UUID player = first.firstPlayer().id();
        register(judge, tournament, first, second, "Первая");
        assertThrows(TeamMembershipException.class, () -> teams.registrationOptions(player, Role.PLAYER));
        assertEquals(List.of(fourth.id()), teams.registrationOptions(third.firstPlayer().id(), Role.PLAYER)
                .pairs().stream().map(PairDto::id).toList());
        register(judge, tournament, third, fourth, "Вторая");
        List<TournamentTeamDto> warned = register(judge, tournament, first, third, "Общая");
        assertEquals(Set.of("Первая", "Вторая"), warned.stream().map(TournamentTeamDto::name).collect(Collectors.toSet()));
        assertEquals("Вторая", teams.leave(fourth.firstPlayer().id()).name());
        register(judge, tournament, third, fourth, "Третья");

        List<TournamentTeamDto> changed = teams.register(judge, Role.DIRECTOR, tournament, first.id(), third.id(), "Общая", ids(warned));
        assertEquals(Set.of("Первая", "Третья"), changed.stream().map(TournamentTeamDto::name).collect(Collectors.toSet()));
        assertTrue(teams.register(judge, Role.DIRECTOR, tournament, first.id(), third.id(), "Общая", ids(changed)).isEmpty());
        assertEquals(List.of("Общая"), teams.dissolutionOptions(judge).teams().stream().map(TournamentTeamDto::name).toList());
        tournaments.removePlayer(judge, player);
        assertTrue(teams.dissolutionOptions(judge).teams().isEmpty());
    }

    @Test
    public void teamsCanBeRegisteredBeforeMovementStartsAndInFinishedFreeTournaments() {
        UUID movingJudge = user();
        UUID moving = create(movingJudge, true);
        assertEquals(true, settings.editSettings(movingJudge).getSetting(TournamentSettings.TEAMS_ENABLED.key().name()).value());
        List<PairDto> movingPairs = pairs(movingJudge, 2);
        assertEquals(moving, teams.registrationOptions(movingJudge, Role.DIRECTOR).tournamentId());
        assertTrue(register(movingJudge, moving, movingPairs.getFirst(), movingPairs.getLast(), "Первая").isEmpty());

        UUID judge = user();
        UUID tournament = create(judge, false);
        List<PairDto> pairs = pairs(judge, 2);
        PairDto first = pairs.getFirst();
        PairDto second = pairs.getLast();
        UUID player = first.firstPlayer().id();
        assertThrows(TournamentAccessException.class, () -> teams.resultTournamentId(player));
        assertTrue(teams.register(player, Role.PLAYER, tournament, first.id(), second.id(), "Игроки", Set.of()).isEmpty());
        assertEquals("Игроки", teams.leave(player).name());
        tournaments.startTournament(judge);
        tournaments.setPreliminaryResultsStatus(judge);
        tournaments.finishTournament(judge);
        assertThrows(TournamentStateException.class, () -> teams.registrationOptions(player, Role.PLAYER));
        assertTrue(register(judge, tournament, first, second, "Финиш").isEmpty());
        assertEquals(tournament, teams.resultTournamentId(player));
        assertThrows(TournamentStateException.class, () -> teams.leave(player));
        assertThrows(TournamentStateException.class, () -> teams.dissolutionOptions(judge));
        settings.editSettings(judge).setSetting(TournamentSettings.TEAMS_ENABLED.key().name(), "false");
        assertThrows(TournamentModeException.class, () -> teams.resultTournamentId(player));
    }

    @Test
    public void migrationsPreloadValidTeamTemplatesForEverySupportedSizeAndRoundCount() {
        for (int slots = 2; slots <= 20; slots += 2) {
            for (int rounds = 1; rounds < slots; rounds++) {
                assertEquals(rounds, MovementMapper.fromDto(templates.find(MovementType.TEAM_ROUND_ROBIN, slots * 2,
                        List.of(rounds)).orElseThrow()).getRoundsCount());
            }
        }
        assertTrue(templates.find(MovementType.HOWELL, 40, List.of(1)).isEmpty());
    }

    @ParameterizedTest
    @CsvSource({"4,12,2", "3,1,1", "5,9,3"})
    public void startsTeamMovementWithOnePhysicalCopyAndKeepsUnassignedPairsOutsideSchedule(int teamsCount, int boards, int rounds) {
        UUID judge = user();
        tournaments.createTournament(judge, boards, "MP", "Команды с движением", rounds, true);
        UUID tournament = current.getByTd(judge).getUuid();
        settings.editSettings(judge).setSetting(TournamentSettings.TEAMS_ENABLED.key().name(), "true");
        List<PairDto> participants = pairs(judge, teamsCount * 2 + 1);
        PairDto outsider = participants.getLast();
        for (int index = 0; index < teamsCount; index++) {
            assertTrue(register(judge, tournament, participants.get(index * 2), participants.get(index * 2 + 1), "Команда " + index).isEmpty());
        }
        UUID unpaired = user();
        tournaments.addPlayer(judge, unpaired);
        assertEquals(teamsCount, tournaments.getStartOptions(judge).teams());

        TeamTournamentStartDto started = tournaments.startTeamTournament(judge, tournament);
        assertTrue(current.getByTd(judge).isTeamMovement());
        assertEquals(rounds, started.relay().size());
        assertEquals(1, started.unassignedPairs());
        assertEquals(1, started.unpairedPlayers());
        assertEquals(List.of(unpaired), tournaments.getAllPlayers(judge).playersWithOutPair().stream().map(UserDto::id).toList());
        assertTrue(movements.getMovementCard(outsider.firstPlayer().id()).isEmpty());
        assertThrows(DomainValidationException.class, () -> tournaments.removePlayer(judge, participants.getFirst().firstPlayer().id()));
        assertThrows(DomainValidationException.class, () -> teams.registrationOptions(judge, Role.DIRECTOR));

        Map<Integer, Set<Integer>> tablesByRound = new HashMap<>();
        Map<Integer, Set<Integer>> boardsByRound = new HashMap<>();
        for (int index = 0; index < teamsCount * 2; index += 2) {
            PairDto ns = participants.get(index);
            PairDto ew = participants.get(index + 1);
            List<PairMovementEntryDto> first = movements.getMovementCard(ns.firstPlayer().id());
            List<PairMovementEntryDto> second = movements.getMovementCardByTd(judge, ew.firstPlayer().id());
            assertEquals(rounds, first.size());
            assertEquals(rounds, second.size());
            for (int round = 0; round < rounds; round++) {
                PairMovementEntryDto home = first.get(round);
                PairMovementEntryDto away = second.get(round);
                assertEquals(home.isRest(), away.isRest());
                if (home.isRest()) continue;
                assertEquals(PairSide.NS, home.pairSide());
                assertEquals(PairSide.EW, away.pairSide());
                assertEquals(home.boards().stream().sorted().toList(), away.boards().stream().sorted().toList());
                tablesByRound.computeIfAbsent(home.round(), ignored -> new HashSet<>()).add(home.table() + 1);
                boardsByRound.computeIfAbsent(home.round(), ignored -> new HashSet<>()).addAll(home.boards());
            }
        }
        for (TeamTournamentStartDto.RelayRound round : started.relay()) {
            assertEquals(teamsCount - teamsCount % 2, tablesByRound.get(round.round()).size());
            assertEquals(tablesByRound.get(round.round()), round.tables().stream().map(TeamTournamentStartDto.Table::number).collect(Collectors.toSet()));
            assertRelayUsesEachBoardOnceAtEveryTable(round, boardsByRound.get(round.round()));
        }

        nodes.findByBoardNumber(tournament, 1).forEach(meeting -> entries.addTournamentBoardEntryByTd(judge, 1,
                new RawBoardEntry("pass", null, null, 0), meeting.ns().firstPlayer().id(), meeting.ew().firstPlayer().id()));
        TeamTournamentReportDto report = teams.getReport(judge, tournament, Optional.empty());
        assertEquals((teamsCount - teamsCount % 2) / 2, report.matches().size());
        assertTrue(report.matches().stream().allMatch(match -> match.boards().getFirst().scored()));
    }

    @Test
    public void missingTeamTemplateKeepsTournamentCreatedAndDoesNotSaveAnyMeetings() {
        UUID judge = user();
        tournaments.createTournament(judge, 12, "IMP", "Командное движение", 2, true);
        UUID tournament = current.getByTd(judge).getUuid();
        settings.editSettings(judge).setSetting(TournamentSettings.TEAMS_ENABLED.key().name(), "true");
        List<PairDto> roster = pairs(judge, 4);
        register(judge, tournament, roster.get(0), roster.get(1), "Первая");
        register(judge, tournament, roster.get(2), roster.get(3), "Вторая");
        assertThrows(DomainValidationException.class, () -> tournaments.startTeamTournament(judge, tournament));
        assertEquals(TournamentStatus.CREATED, current.getByTd(judge).getStatus());
        assertFalse(current.getByTd(judge).isTeamMovement());
        assertEquals(0, nodes.getRoundsCount(tournament));
    }

    private void assertRelayUsesEachBoardOnceAtEveryTable(TeamTournamentStartDto.RelayRound round, Set<Integer> expected) {
        List<Integer> positions = new ArrayList<>(round.tables().stream().map(TeamTournamentStartDto.Table::firstBoard).toList());
        positions.addAll(round.reserve().reversed());
        assertEquals(round.steps(), positions.size());
        assertEquals(expected.size(), positions.stream().filter(java.util.Objects::nonNull).count());
        List<Set<Integer>> played = round.tables().stream().<Set<Integer>>map(table -> new HashSet<>()).toList();
        for (int step = 0; step < round.steps(); step++) {
            for (int table = 0; table < played.size(); table++) {
                Integer board = positions.get(table);
                if (board != null) assertTrue(played.get(table).add(board));
            }
            Collections.rotate(positions, 1);
        }
        played.forEach(atTable -> assertEquals(expected, atTable));
    }

    @Test
    public void reportUsesApprovedResultsOfTheTwoTablesAndHonorsScoringOverride() {
        UUID judge = user();
        UUID tournament = create(judge, false);
        List<PairDto> pairs = pairs(judge, 4);
        PairDto first = pairs.get(0);
        PairDto second = pairs.get(1);
        PairDto third = pairs.get(2);
        PairDto fourth = pairs.get(3);
        register(judge, tournament, first, second, "Первая");
        register(judge, tournament, third, fourth, "Вторая");
        tournaments.startTournament(judge);
        entries.addTournamentBoardEntryForPlayer(first.firstPlayer().id(), 1, new RawBoardEntry("4S", "N", "hA", 0),
                third.firstPlayer().id(), PairSide.NS);
        entries.addTournamentBoardEntryForPlayer(fourth.firstPlayer().id(), 1, new RawBoardEntry("pass", null, null, 0),
                second.firstPlayer().id(), PairSide.NS);
        entries.addTournamentBoardEntryForPlayer(first.firstPlayer().id(), 2, new RawBoardEntry("pass", null, null, 0),
                third.firstPlayer().id(), PairSide.NS);
        tournaments.setPreliminaryResultsStatus(judge);

        TeamTournamentReportDto mp = teams.getReport(first.firstPlayer().id(), tournament, Optional.empty());
        TeamTournamentReportDto imp = teams.getReport(judge, tournament, Optional.of(CountType.MEDIAN_IMPS));
        assertEquals(List.of("Первая", "Вторая"), imp.standings().stream().map(row -> row.team().name()).toList());
        assertEquals(List.of(9, -9), imp.standings().stream().map(TeamTournamentReportDto.Standing::points).toList());
        assertEquals(List.of(2, 0), mp.standings().stream().map(TeamTournamentReportDto.Standing::points).toList());
        assertFalse(imp.matches().getFirst().boards().getLast().scored());
        assertEquals(2, imp.protocols().size());
    }

    @ParameterizedTest
    @CsvSource({"IMP,9,-9,5", "MP,2,0,100"})
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void boardProtocolsCompareApprovedTablesFromEachPlayersPerspective(String scoring, int homePoints, int awayPoints,
                                                                              double firstTableFieldPoints) {
        committedUsers = new ArrayList<>();
        UUID judge = user();
        UUID tournament = create(judge, false, scoring);
        committedTournament = tournament;
        List<PairDto> pairs = pairs(judge, 4);
        PairDto homeNs = pairs.get(0);
        PairDto homeEw = pairs.get(1);
        PairDto awayEw = pairs.get(2);
        PairDto awayNs = pairs.get(3);
        UUID firstWriter = homeNs.firstPlayer().id();
        UUID secondWriter = awayNs.firstPlayer().id();
        UUID confirmer = homeEw.firstPlayer().id();
        register(judge, tournament, homeNs, homeEw, "Первая");
        register(judge, tournament, awayEw, awayNs, "Вторая");
        userSettings.setSetting(confirmer, SettingKey.REQUEST_RESULT_CONFIRMATION.name(), "true");
        userSettings.setSetting(confirmer, SettingKey.NOTIFY_OWN_BOARD_RESULTS.name(), "true");
        tournaments.startTournament(judge);

        PairBoardResult first = entries.addTournamentBoardEntryForPlayer(firstWriter, 1, new RawBoardEntry("4S", "N", "hA", 0),
                awayEw.firstPlayer().id(), PairSide.NS);
        int boardId = first.entry().board().id();
        ArgumentCaptor<PairBoardResult> delivery = ArgumentCaptor.forClass(PairBoardResult.class);
        verify(sender).sendProtocol(eq(firstWriter), delivery.capture(), eq(false));
        TeamBoardProtocolDto incomplete = delivery.getValue().teamProtocol();
        assertEquals(first.entryId(), incomplete.ownTable().entry().id());
        assertEquals(homeEw.id(), incomplete.teammatesTable().pair().id());
        assertNull(incomplete.teammatesTable().entry());
        assertNull(incomplete.teamPoints());
        assertEquals(incomplete, boardProtocols.getByNumber(firstWriter, 1).teamProtocol());
        assertNull(boardProtocols.getById(judge, boardId).teamProtocol());

        PairBoardResult draft = entries.addTournamentBoardEntryForPlayer(secondWriter, 1,
                new RawBoardEntry("pass", null, null, 0), confirmer, PairSide.NS);
        assertNull(boardProtocols.getById(firstWriter, boardId).teamProtocol().teammatesTable().entry());
        assertEquals(BoardEntryConfirmationOutcome.APPROVED, confirmations.confirm(confirmer, draft.entryId(), draft.revision()));

        verify(sender).sendProtocol(eq(secondWriter), delivery.capture(), eq(false));
        TeamBoardProtocolDto away = delivery.getValue().teamProtocol();
        assertEquals("Вторая", away.teamName());
        assertEquals(first.entryId(), away.teammatesTable().entry().id());
        assertEquals(awayPoints, away.teamPoints());
        verify(sender).sendFullResult(eq(confirmer), delivery.capture(), eq(false));
        TeamBoardProtocolDto home = delivery.getValue().teamProtocol();
        assertEquals(draft.entryId(), home.ownTable().entry().id());
        assertEquals(homePoints, home.teamPoints());
        TournamentProtocolDto completed = boardProtocols.getByNumber(confirmer, 1);
        assertEquals(home, completed.teamProtocol());
        assertEquals(firstTableFieldPoints, completed.protocol().get(home.teammatesTable().entry()));

        settings.editSettings(judge).setSetting(TournamentSettings.TEAMS_ENABLED.key().name(), "false");
        assertNull(boardProtocols.getById(firstWriter, boardId).teamProtocol());
    }

    @AfterEach
    public void isolateCommittedScenarioFromOtherTests() {
        if (committedUsers == null || committedUsers.isEmpty()) {
            return;
        }
        transactions.executeTransactional(() -> {
            NamedParameterJdbcTemplate namedJdbc = new NamedParameterJdbcTemplate(jdbc);
            Map<String, List<UUID>> parameters = Map.of("users", committedUsers);
            namedJdbc.update("DELETE FROM user_settings WHERE user_id IN (:users)", parameters);
            namedJdbc.update("UPDATE users SET removed = true WHERE id IN (:users)", parameters);
            if (committedTournament != null) {
                jdbc.update("UPDATE tournaments SET removed = true WHERE id = ?", committedTournament);
            }
        });
    }

    private UUID create(UUID judge, boolean movement) {
        return create(judge, movement, "MP");
    }

    private UUID create(UUID judge, boolean movement, String scoring) {
        tournaments.createTournament(judge, movement ? 8 : null, scoring, "Командный зачёт", null, movement);
        String key = TournamentSettings.TEAMS_ENABLED.key().name();
        assertEquals(false, settings.editSettings(judge).getSetting(key).value());
        settings.editSettings(judge).setSetting(key, "true");
        return current.getByTd(judge).getUuid();
    }

    private List<PairDto> pairs(UUID judge, int count) {
        IntStream.range(0, count).forEach(index -> tournaments.addPair(judge, user(), user()));
        return tournaments.getAllPlayers(judge).pairs();
    }

    private List<TournamentTeamDto> register(UUID judge, UUID tournament, PairDto first, PairDto second, String name) {
        return teams.register(judge, Role.DIRECTOR, tournament, first.id(), second.id(), name, Set.of());
    }

    private Set<UUID> ids(List<TournamentTeamDto> selected) {
        return selected.stream().map(TournamentTeamDto::id).collect(Collectors.toSet());
    }

    private UUID user() {
        UUID userId = users.register(new UserDto(null, "teams_" + UUID.randomUUID(), "Анна", "Иванова", 5d));
        if (committedUsers != null) {
            committedUsers.add(userId);
        }
        return userId;
    }
}
