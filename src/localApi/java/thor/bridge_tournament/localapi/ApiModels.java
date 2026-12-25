package thor.bridge_tournament.localapi;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.Valid;
import thor.bridge_tournament.core.domain.movement.MovementBodyNode;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.UserSettingDto;
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.board.PairBoardResult;
import thor.bridge_tournament.core.port.dto.board.RawBoardEntry;
import thor.bridge_tournament.core.port.dto.board.BoardHandConflictDto;
import thor.bridge_tournament.core.port.dto.movement.MovementDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentTeamDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TeamBoardProtocolDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TeamTournamentReportDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentProtocolDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentReportDto;
import thor.bridge_tournament.core.port.dto.tournament_result.PersonalTournamentResultsDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentResultsDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentDto;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class ApiModels {
    private ApiModels() {}

    public record CreatedId<T>(T id) {}

    public record Profile(@NotBlank String name, @NotBlank String surname, String username, Double sportCategory) {
        public UserDto toPort(UUID id) {
            return new UserDto(id, username, name, surname, sportCategory);
        }
    }

    public record EntryInput(@NotBlank String contract, String declarer, String lead, @NotNull Integer result) {
        public RawBoardEntry toPort() {
            return new RawBoardEntry(contract, declarer, lead, result);
        }
    }

    public record ScoredEntry(BoardEntryDto entry, double points) {}

    public record Protocol(BoardDto board, String countType, List<ScoredEntry> entries, TeamBoardProtocolDto teamProtocol) {
        public static Protocol from(TournamentProtocolDto protocol) {
            return new Protocol(protocol.board(), protocol.countType(), scoredEntries(protocol.protocol()), protocol.teamProtocol());
        }
    }

    public record EntryResult(UUID entryId, String countType, int points, double duplicatePoints,
                              List<ScoredEntry> protocol, BoardEntryDto entry, String warning, TeamBoardProtocolDto teamProtocol) {
        public static EntryResult from(PairBoardResult result) {
            return new EntryResult(result.entryId(), result.countType(), result.points(), result.duplicatePoints(),
                    scoredEntries(result.protocol()), result.entry(), result.warning(), result.teamProtocol());
        }
    }

    public record Report(TournamentResultsDto results, List<Protocol> protocols, List<PersonalTournamentResultsDto> personalResults) {
        public static Report from(TournamentReportDto report) {
            return new Report(report.results(), report.protocols().stream().map(Protocol::from).toList(), report.personalResults());
        }
    }

    public record TeamReport(TournamentDto tournament, List<TournamentTeamDto> teams,
                             List<TeamTournamentReportDto.Standing> standings, List<TeamTournamentReportDto.Match> matches,
                             List<Protocol> protocols) {
        public static TeamReport from(TeamTournamentReportDto report) {
            return new TeamReport(report.tournament(), report.teams(), report.standings(), report.matches(),
                    report.protocols().stream().map(Protocol::from).toList());
        }
    }

    public record Setting(String key, String title, Object value, Object defaultValue) {
        public static Setting from(UserSettingDto<?> value) {
            return new Setting(value.setting().key().name(), value.setting().title(), value.value(), value.setting().defaultValue());
        }
    }

    public record SettingValue(@NotBlank String value) {}

    public record MovementInput(@NotBlank String type, @NotNull @Positive Integer roundsCount,
                                @NotNull @Positive Integer pairsCount, @NotNull List<@NotNull MovementBodyNode> body, String description) {
        public MovementDto toPort() {
            return new MovementDto(type, roundsCount, pairsCount, body);
        }
    }

    public record PbnInput(@NotBlank String pbn) {}

    public record Hand(String hand) {}

    public record HandInput(@NotBlank String hand, String confirmedPreviousHand) {}

    public record HandResolution(@NotBlank String hand, String confirmedPreviousHand,
                                 @NotNull @Valid BoardHandConflictDto.Confirmation confirmation) {}

    public record HandSaved(boolean restoredFourthHand) {}

    private static List<ScoredEntry> scoredEntries(Map<BoardEntryDto, Double> protocol) {
        return protocol.entrySet().stream().map(value -> new ScoredEntry(value.getKey(), value.getValue())).toList();
    }
}
