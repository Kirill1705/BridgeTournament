package thor.bridge_tournament.localapi;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import thor.bridge_tournament.core.domain.tournament.CountType;
import thor.bridge_tournament.core.port.dto.tournament.TournamentTeamDto;
import thor.bridge_tournament.core.port.input.TournamentTeamService;
import thor.bridge_tournament.core.port.input.TournamentTeamService.DissolutionOptions;
import thor.bridge_tournament.core.port.input.TournamentTeamService.RegistrationOptions;
import thor.bridge_tournament.core.port.input.TournamentTeamService.Role;
import thor.bridge_tournament.localapi.ApiModels.TeamReport;
import thor.bridge_tournament.localapi.security.ActorId;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static thor.bridge_tournament.localapi.ApiPaths.*;

@RestController
@RequestMapping(CURRENT_TOURNAMENT)
public class TeamController {
    private static final String PLAYER_TEAM = PLAYER + "/team";
    private static final String DIRECTOR_TEAMS = DIRECTOR + TEAMS;
    private static final String OPTIONS = "/registration-options";
    private final TournamentTeamService teams;

    public TeamController(TournamentTeamService teams) {
        this.teams = teams;
    }

    @GetMapping(PLAYER_TEAM + OPTIONS)
    public RegistrationOptions playerRegistrationOptions(@ActorId UUID actor) {
        return teams.registrationOptions(actor, Role.PLAYER);
    }

    @PostMapping(PLAYER_TEAM)
    public ResponseEntity<ProblemDetail> registerAsPlayer(@ActorId UUID actor, @RequestBody @Valid TeamInput input) {
        return registrationResponse(teams.register(actor, Role.PLAYER, input.tournamentId(), input.firstPairId(),
                input.secondPairId(), input.name(), Set.of()));
    }

    @DeleteMapping(PLAYER_TEAM)
    public TournamentTeamDto leave(@ActorId UUID actor) {
        return teams.leave(actor);
    }

    @GetMapping(DIRECTOR_TEAMS + OPTIONS)
    public RegistrationOptions directorRegistrationOptions(@ActorId UUID actor) {
        return teams.registrationOptions(actor, Role.DIRECTOR);
    }

    @GetMapping(DIRECTOR_TEAMS)
    public DissolutionOptions dissolutionOptions(@ActorId UUID actor) {
        return teams.dissolutionOptions(actor);
    }

    @PostMapping(DIRECTOR_TEAMS)
    public ResponseEntity<ProblemDetail> registerAsDirector(@ActorId UUID actor, @RequestBody @Valid TeamInput input) {
        return registrationResponse(teams.register(actor, Role.DIRECTOR, input.tournamentId(), input.firstPairId(),
                input.secondPairId(), input.name(), input.confirmedTeamIds()));
    }

    @DeleteMapping(DIRECTOR_TEAMS + TEAM_ID)
    public TournamentTeamDto dissolve(@ActorId UUID actor, @PathVariable UUID teamId, @RequestParam UUID tournamentId) {
        return teams.dissolve(actor, tournamentId, teamId);
    }

    @GetMapping("/team-results")
    public TeamReport results(@ActorId UUID actor, @RequestParam Optional<CountType> scoring,
                              @RequestParam(required = false) UUID tournamentId) {
        UUID selected = tournamentId == null ? teams.resultTournamentId(actor) : tournamentId;
        return TeamReport.from(teams.getReportIfTeamsEnabled(actor, selected, scoring));
    }

    private ResponseEntity<ProblemDetail> registrationResponse(List<TournamentTeamDto> conflicts) {
        if (conflicts.isEmpty()) {
            return ResponseEntity.noContent().build();
        }
        return ResponseEntity.of(ApiErrors.conflict("team-replacement-required",
                "Подтвердите роспуск прежних команд.", "teams", conflicts)).build();
    }

    public record TeamInput(@NotNull UUID tournamentId, @NotNull UUID firstPairId, @NotNull UUID secondPairId,
                            @NotBlank String name, Set<@NotNull UUID> confirmedTeamIds) {
        public TeamInput {
            confirmedTeamIds = confirmedTeamIds == null ? Set.of() : confirmedTeamIds;
        }
    }
}
