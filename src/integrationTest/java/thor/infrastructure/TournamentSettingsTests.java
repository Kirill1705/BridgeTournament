package thor.infrastructure;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import thor.bridge_tournament.core.domain.CurrentTournamentManager;
import thor.bridge_tournament.core.domain.board.PairSide;
import thor.bridge_tournament.core.domain.settings.TournamentSettings;
import thor.bridge_tournament.core.domain.tournament.CountType;
import thor.bridge_tournament.core.exception.TournamentAccessException;
import thor.bridge_tournament.core.exception.TournamentNotFoundException;
import thor.bridge_tournament.core.exception.TournamentSelectionChangedException;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.UserSettingDto;
import thor.bridge_tournament.core.port.dto.board.RawBoardEntry;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentReportDto;
import thor.bridge_tournament.core.port.input.SettingsEditor;
import thor.bridge_tournament.core.port.input.TournamentBoardEntryService;
import thor.bridge_tournament.core.port.input.TournamentResultService;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.input.TournamentSettingsService;
import thor.bridge_tournament.core.port.input.UserService;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

@InfrastructureTest
public class TournamentSettingsTests {
    private static final String TRIM = TournamentSettings.IMP_TRIM.key().name();

    @Autowired private CurrentTournamentManager current;
    @Autowired private TournamentService tournaments;
    @Autowired private TournamentSettingsService settings;
    @Autowired private UserService users;
    @Autowired private TournamentBoardEntryService entries;
    @Autowired private TournamentResultService results;
    @Autowired private JdbcTemplate jdbc;

    @Test
    public void judgesShareNumericJsonbSettingsForTheirMpTournament() {
        UUID owner = player();
        UUID judge = player();
        UUID player = player();
        UUID tournament = createMpTournament(owner);
        tournaments.addTournamentDirector(owner, judge);
        tournaments.addPlayer(owner, player);
        UUID otherOwner = player();
        UUID otherTournament = createMpTournament(otherOwner);
        current.getCurrentTournamentRepository().switchPlayer(otherTournament, judge);
        SettingsEditor edit = settings.editSettings(judge);
        assertEquals(List.of(TournamentSettings.IMP_TRIM, TournamentSettings.TEAMS_ENABLED), edit.settings());
        assertEquals(0.1, edit.getSetting(TRIM).value());
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM tournament_settings WHERE tournament_id = ?", Integer.class, tournament));

        edit.setSetting(TRIM, "12,5%");
        edit.setSetting(TRIM, "12.5");
        assertEquals(0.125, settings.editSettings(owner).getSetting(TRIM).value());
        assertEquals(0.1, settings.editSettings(otherOwner).getSetting(TRIM).value());
        assertEquals(CountType.MP.name(), current.getTournamentRepository().getById(tournament).countType());
        assertEquals("number", jdbc.queryForObject("SELECT jsonb_typeof(value) FROM tournament_settings WHERE tournament_id = ?",
                String.class, tournament));
        assertEquals(List.of(0.125, false), settings.readSettings(player, tournament).stream().map(UserSettingDto::value).toList());
        assertEquals(List.of(0.125, false), settings.readSettings(judge, tournament).stream().map(UserSettingDto::value).toList());
        assertThrows(TournamentSelectionChangedException.class, () -> settings.readSettings(otherOwner, tournament));
        assertThrows(TournamentNotFoundException.class, () -> settings.editSettings(player));
    }

    @Test
    public void staleOrUnauthorizedDirectorBindingCannotSaveSettings() {
        UUID oldOwner = player();
        UUID newOwner = player();
        UUID judge = player();
        createMpTournament(oldOwner);
        UUID next = createMpTournament(newOwner);
        tournaments.addTournamentDirector(oldOwner, judge);
        SettingsEditor previous = settings.editSettings(judge);
        current.getCurrentTournamentRepository().switchTd(next, judge);

        assertThrows(TournamentAccessException.class, () -> settings.editSettings(judge));
        assertThrows(TournamentSelectionChangedException.class, () -> previous.getSetting(TRIM));
        assertThrows(TournamentSelectionChangedException.class, () -> previous.setSetting(TRIM, "20"));
        assertEquals(0.1, settings.editSettings(oldOwner).getSetting(TRIM).value());
        assertEquals(0.1, settings.editSettings(newOwner).getSetting(TRIM).value());
    }

    @Test
    public void mpPlayerCanRequestFullImpReportWithTheJudgesStoredTrim() {
        UUID judge = player();
        createMpTournament(judge);
        List<UUID> players = IntStream.range(0, 12).mapToObj(index -> player()).toList();
        for (int index = 0; index < players.size(); index += 2) {
            tournaments.addPair(judge, players.get(index), players.get(index + 1));
        }
        settings.editSettings(judge).setSetting(TRIM, "34");
        tournaments.startTournament(judge);
        for (int index = 0; index < players.size(); index += 4) {
            RawBoardEntry result = index == 0 ? new RawBoardEntry("7NT", "N", "cK", 0)
                    : new RawBoardEntry("pass", null, null, 0);
            entries.addTournamentBoardEntryForPlayer(players.get(index), 1, result, players.get(index + 2), PairSide.NS);
        }
        tournaments.setPreliminaryResultsStatus(judge);

        TournamentReportDto imps = results.getReport(players.getFirst(), Optional.of(CountType.MEDIAN_IMPS));
        TournamentReportDto mp = results.getReport(players.getFirst(), Optional.empty());
        assertEquals(CountType.MEDIAN_IMPS.name(), imps.results().tournament().countType());
        assertEquals(List.of(17d, 0d, 0d), List.copyOf(imps.protocols().getFirst().protocol().values()));
        assertEquals(6, imps.personalResults().size());
        assertEquals(CountType.MP.name(), mp.results().tournament().countType());
        assertEquals(List.of(100d, 25d, 25d), List.copyOf(mp.protocols().getFirst().protocol().values()));
    }

    private UUID createMpTournament(UUID owner) {
        tournaments.createTournament(owner, null, "MP", "Тест настроек", null, false);
        return current.getByTd(owner).getUuid();
    }

    private UUID player() {
        return users.register(new UserDto(null, "tournament_settings_" + UUID.randomUUID(), "Анна", "Иванова", 5d));
    }
}
