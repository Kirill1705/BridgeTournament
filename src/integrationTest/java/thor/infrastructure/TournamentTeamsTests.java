package thor.infrastructure;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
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
import thor.bridge_tournament.core.domain.movement.MovementBodyNode;
import thor.bridge_tournament.core.domain.movement.ScheduledBoard;
import thor.bridge_tournament.core.domain.movement.ScheduledBoard.Placement;
import thor.bridge_tournament.core.port.dto.movement.MovementDto;
import thor.bridge_tournament.core.port.input.TournamentScheduleService;
import thor.bridge_tournament.core.port.input.TournamentScheduleService.Edit;
import thor.bridge_tournament.core.port.input.TournamentScheduleService.TemplateOption;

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
    @Autowired private TournamentScheduleService scheduling;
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
    public void migrationsLeaveTheGlobalTeamCatalogEmpty() {
        for (int slots = 2; slots <= 20; slots += 2) {
            assertTrue(templates.find(MovementType.TEAM_ROUND_ROBIN, slots * 2, IntStream.range(1, slots).boxed().toList()).isEmpty());
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {3, 5})
    public void oddTeamTemplatesKeepTheirExactTablesAndBoardPackages(int teamCount) {
        UUID judge = user();
        tournaments.createTournament(judge, "IMP", "Турнир с обменом пакетами");
        UUID tournament = current.getByTd(judge).getUuid();
        settings.editSettings(judge).setSetting(TournamentSettings.TEAMS_ENABLED.key().name(), "true");
        List<PairDto> participants = pairs(judge, 2 * teamCount);
        for (int team = 0; team < teamCount; team++) {
            assertTrue(register(judge, tournament, participants.get(2 * team), participants.get(2 * team + 1),
                    "Команда " + team).isEmpty());
        }

        int[][] packages = teamCount == 3
                ? new int[][]{{1, 2, 3}, {3, 1, 2}}
                : new int[][]{{1, 3, 2, 4, 5}, {2, 4, 1, 3, 6}, {5, 1, 3, 2, 4}, {6, 2, 4, 1, 3}};
        int packSize = teamCount == 3 ? 6 : 3;
        List<MovementBodyNode> schedule = new ArrayList<>();
        for (int round = 0; round < packages.length; round++) {
            int shift = round < packages.length / 2 ? 1 : -1;
            for (int table = 0; table < teamCount; table++) {
                int opponent = Math.floorMod(table + shift, teamCount);
                schedule.add(new MovementBodyNode(2 * table + 1, 2 * opponent + 2, packages[round][table], round + 1, table));
            }
        }
        String title = "Два матча по шесть сдач";
        movements.addMovementTemplate(judge, title, new MovementDto("team_round_robin", packages.length, 2 * teamCount, schedule));
        TemplateOption template = scheduling.templates(judge, tournament, 18).stream()
                .filter(option -> title.equals(option.description())).findFirst().orElseThrow();
        assertTrue(scheduling.templates(judge, tournament, 16).stream().noneMatch(option -> option.id().equals(template.id())));

        Edit proposal = scheduling.planTemplate(judge, tournament, 18, template.id());
        assertEquals(12 * teamCount, proposal.additions().size());
        for (Placement slot : proposal.additions()) {
            int pack = packages[slot.round() - 1][slot.table()];
            assertEquals(pack, (slot.board() - 1) / packSize + 1);
        }
        for (PairDto pair : participants) {
            List<Integer> boards = proposal.additions().stream().filter(slot -> slot.hasPair(pair.id()))
                    .map(Placement::board).distinct().toList();
            assertEquals(12, boards.size());
        }
        assertTrue(proposal.conflicts().isEmpty());
        scheduling.apply(judge, proposal, false);
        Set<Placement> saved = scheduling.schedule(judge).boards().stream()
                .map(ScheduledBoard::placement).collect(Collectors.toSet());
        assertEquals(Set.copyOf(proposal.additions()), saved);
    }

    @ParameterizedTest
    @ValueSource(ints = {2, 3, 4})
    public void teamTemplateIsExplicitlyPlannedAndUsesEachBoardOnOneTablePerRound(int teamsCount) {
        UUID judge = user();
        tournaments.createTournament(judge, "MP", "Команды с расписанием");
        UUID tournament = current.getByTd(judge).getUuid();
        settings.editSettings(judge).setSetting(TournamentSettings.TEAMS_ENABLED.key().name(), "true");
        List<PairDto> participants = pairs(judge, teamsCount * 2 + 1);
        for (int index = 0; index < teamsCount; index++) {
            assertTrue(register(judge, tournament, participants.get(index * 2), participants.get(index * 2 + 1), "Команда " + index).isEmpty());
        }
        UUID unpaired = user();
        tournaments.addPlayer(judge, unpaired);
        int slots = teamsCount + teamsCount % 2;
        int boards = 2 * slots;
        List<MovementBodyNode> schedule = new ArrayList<>();
        for (int round = 0; round < slots; round++) {
            for (int table = 0; table < slots; table++) {
                int opponent = table ^ 1;
                schedule.add(new MovementBodyNode(2 * table + 1, 2 * opponent + 2, (table + round) % slots + 1, round + 1, table));
            }
        }
        String title = "Командный шаблон для проверки";
        movements.addMovementTemplate(judge, title, new MovementDto("team_round_robin", slots, 2 * slots, schedule));
        TemplateOption template = scheduling.templates(judge, tournament, boards).stream()
                .filter(option -> option.label().contains(title)).findFirst().orElseThrow();

        Edit proposal = scheduling.planTemplate(judge, tournament, boards, template.id());
        assertTrue(proposal.repeatedOpponents());
        assertTrue(proposal.conflicts().isEmpty());
        assertEquals(proposal.additions().size(), proposal.additions().stream().map(slot -> List.of(slot.round(), slot.board())).distinct().count());
        scheduling.apply(judge, proposal, false);
        assertEquals(TournamentStatus.CREATED, current.getByTd(judge).getStatus());
        tournaments.startTournament(judge, tournament);

        assertTrue(current.getByTd(judge).isTeamMovement());
        assertEquals(List.of(unpaired), tournaments.getAllPlayers(judge).playersWithOutPair().stream().map(UserDto::id).toList());
        assertTrue(movements.getMovementCard(participants.getLast().firstPlayer().id()).isEmpty());
        assertThrows(DomainValidationException.class, () -> tournaments.removePlayer(judge, participants.getFirst().firstPlayer().id()));
        assertTrue(teams.registrationOptions(judge, Role.DIRECTOR).teamMovement());
        assertThrows(DomainValidationException.class, () -> teams.registrationOptions(participants.getLast().firstPlayer().id(), Role.PLAYER));
        assertThrows(DomainValidationException.class, () -> teams.leave(participants.getFirst().firstPlayer().id()));
        nodes.findByBoardNumber(tournament, 1).forEach(meeting -> entries.addTournamentBoardEntryByTd(judge, 1,
                new RawBoardEntry("pass", null, null, 0), meeting.ns().firstPlayer().id(), meeting.ew().firstPlayer().id()));
        TeamTournamentReportDto report = teams.getReport(judge, tournament, Optional.empty());
        assertEquals(teamsCount / 2, report.matches().size());
        assertTrue(report.matches().stream().allMatch(match -> match.boards().getFirst().scored()));

        TournamentTeamService.DissolutionOptions options = teams.dissolutionOptions(judge);
        assertTrue(options.teamMovement());
        TournamentTeamDto dissolved = teams.dissolve(judge, tournament, options.teams().getFirst().id());
        assertTrue(register(judge, tournament, dissolved.firstPair(), dissolved.secondPair(), "Перезаписанная команда").isEmpty());
        assertEquals(proposal.additions().size(), scheduling.schedule(judge).boards().size());
        settings.editSettings(judge).setSetting(TournamentSettings.TEAMS_ENABLED.key().name(), "false");
        assertThrows(TournamentModeException.class, () -> teams.getReportIfTeamsEnabled(judge, tournament, Optional.empty()));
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
        assertEquals(incomplete, first.teamProtocol());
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
