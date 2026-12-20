package thor.bridge_tournament.localapi;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentPlayers;
import thor.bridge_tournament.core.port.input.TournamentSettingsService;
import thor.bridge_tournament.core.port.output.repository.TournamentTeamRepository.Team;
import thor.bridge_tournament.core.service.access.TournamentOperationsQueries;
import thor.bridge_tournament.core.service.access.TournamentOperationsQueries.BoardStatus;
import thor.bridge_tournament.core.service.access.TournamentOperationsQueries.PendingEntry;
import thor.bridge_tournament.core.service.access.TournamentOperationsQueries.Readiness;
import thor.bridge_tournament.core.service.access.TournamentOperationsQueries.ScheduledMeeting;
import thor.bridge_tournament.localapi.ApiModels.Setting;
import thor.bridge_tournament.localapi.security.ActorId;
import thor.bridge_tournament.presentation.DomainErrorMessages;

import java.util.List;
import java.util.UUID;

import static thor.bridge_tournament.localapi.ApiPaths.*;

@RestController
@RequestMapping(TOURNAMENTS + TOURNAMENT_ID)
public class TournamentQueryController {
    private final TournamentOperationsQueries queries;
    private final TournamentSettingsService settings;

    public TournamentQueryController(TournamentOperationsQueries queries, TournamentSettingsService settings) {
        this.queries = queries;
        this.settings = settings;
    }

    @GetMapping(SETTINGS)
    public List<Setting> settings(@ActorId UUID actor, @PathVariable UUID tournamentId) {
        return settings.readSettings(actor, tournamentId).stream().map(Setting::from).toList();
    }

    @GetMapping(PLAYERS)
    public TournamentPlayers players(@ActorId UUID actor, @PathVariable UUID tournamentId) {
        return queries.roster(actor, tournamentId);
    }

    @GetMapping(DIRECTORS)
    public List<UserDto> directors(@ActorId UUID actor, @PathVariable UUID tournamentId) {
        return queries.directors(actor, tournamentId);
    }

    @GetMapping(TEAMS)
    public List<Team> teams(@ActorId UUID actor, @PathVariable UUID tournamentId) {
        return queries.teams(actor, tournamentId);
    }

    @GetMapping("/readiness")
    public TransitionReadiness readiness(@ActorId UUID actor, @PathVariable UUID tournamentId,
            @RequestParam @Pattern(regexp = "start|publish_preliminary|finish") String transition) {
        Readiness result = queries.readiness(actor, tournamentId, transition);
        return new TransitionReadiness(result.blockers().stream().map(DomainErrorMessages::describe).toList(),
                result.warnings(), result.roster());
    }

    @GetMapping(BOARDS)
    public List<BoardStatus> boards(@ActorId UUID actor, @PathVariable UUID tournamentId) {
        return queries.boardStatuses(actor, tournamentId);
    }

    @GetMapping("/confirmations")
    public List<PendingEntry> confirmations(@ActorId UUID actor, @PathVariable UUID tournamentId,
            @RequestParam @Pattern(regexp = "mine_to_confirm|mine_submitted|tournament") String scope) {
        return queries.confirmations(actor, tournamentId, scope);
    }

    @GetMapping(DIRECTOR + BOARDS + BOARD_NUMBER + MEETINGS)
    public List<ScheduledMeeting> meetings(@ActorId UUID actor, @PathVariable UUID tournamentId,
            @PathVariable @Positive int boardNumber, @RequestParam(required = false) UUID pairId) {
        return queries.meetingsForDirector(actor, tournamentId, boardNumber, pairId);
    }

    @GetMapping(BOARDS + BOARD_NUMBER + "/team-diagnostics")
    public TeamDiagnostics teamDiagnostics(@ActorId UUID actor, @PathVariable UUID tournamentId,
            @PathVariable @Positive int boardNumber, @RequestParam(required = false) UUID teamId,
            @RequestParam(required = false) UUID opponentTeamId) {
        return new TeamDiagnostics(queries.teamPairsPlayedDifferentOpponents(actor, tournamentId, boardNumber, teamId, opponentTeamId));
    }

    public record TransitionReadiness(List<String> blockers, List<String> warnings, TournamentPlayers roster) {}

    public record TeamDiagnostics(boolean differentOpponents) {}
}
