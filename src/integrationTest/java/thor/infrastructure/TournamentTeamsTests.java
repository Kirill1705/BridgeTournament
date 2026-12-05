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
import thor.bridge_tournament.core.exception.TeamMembershipException;
import thor.bridge_tournament.core.exception.TournamentAccessException;
import thor.bridge_tournament.core.exception.TournamentModeException;
import thor.bridge_tournament.core.exception.TournamentStateException;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.board.BoardEntryConfirmationOutcome;
import thor.bridge_tournament.core.port.dto.board.PairBoardResult;
import thor.bridge_tournament.core.port.dto.board.RawBoardEntry;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentTeamDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TeamBoardProtocolDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TeamTournamentReportDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentProtocolDto;
import thor.bridge_tournament.core.port.input.BoardEntryConfirmationService;
import thor.bridge_tournament.core.port.input.BoardProtocolService;
import thor.bridge_tournament.core.port.input.TournamentBoardEntryService;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.input.TournamentSettingsService;
import thor.bridge_tournament.core.port.input.TournamentTeamService;
import thor.bridge_tournament.core.port.input.TournamentTeamService.Role;
import thor.bridge_tournament.core.port.input.UserService;
import thor.bridge_tournament.core.port.input.UserSettingsService;
import thor.bridge_tournament.core.port.output.BoardResultSender;
import thor.bridge_tournament.core.port.output.TransactionalManager;

import java.util.ArrayList;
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
    public void settingCanBeEnabledWithMovementButTeamOperationsRequireFreeMovementAndAllowFinishedDirectorRegistration() {
        UUID movingJudge = user();
        create(movingJudge, true);
        assertEquals(true, settings.editSettings(movingJudge).getSetting(TournamentSettings.TEAMS_ENABLED.key().name()).value());
        assertThrows(TournamentModeException.class, () -> teams.registrationOptions(movingJudge, Role.DIRECTOR));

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
