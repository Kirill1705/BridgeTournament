package thor.bridge_tournament.localapi;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import thor.bridge_tournament.core.domain.tournament.CountType;
import thor.bridge_tournament.core.port.dto.tournament_result.PairTournamentResultDto;
import thor.bridge_tournament.core.port.dto.tournament_result.PersonalTournamentResultsDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentResultsDto;
import thor.bridge_tournament.core.port.input.TournamentResultService;
import thor.bridge_tournament.localapi.ApiModels.Protocol;
import thor.bridge_tournament.localapi.ApiModels.Report;
import thor.bridge_tournament.localapi.security.ActorId;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static thor.bridge_tournament.localapi.ApiPaths.*;

@RestController
@RequestMapping(CURRENT_TOURNAMENT)
public class TournamentResultsController {
    private final TournamentResultService results;

    public TournamentResultsController(TournamentResultService results) {
        this.results = results;
    }

    @GetMapping(RESULTS)
    public TournamentResultsDto results(@ActorId UUID actor, @RequestParam(required = false) UUID tournamentId) {
        return tournamentId == null ? results.getResults(actor) : results.getResults(actor, tournamentId);
    }

    @GetMapping(RESULTS + "/ranks")
    public List<PairTournamentResultDto> ranks(@ActorId UUID actor) {
        return results.getRanks(actor);
    }

    @GetMapping(RESULTS + "/report")
    public Report report(@ActorId UUID actor, @RequestParam Optional<CountType> scoring,
                         @RequestParam(required = false) UUID tournamentId) {
        return Report.from(tournamentId == null ? results.getReport(actor, scoring) : results.getReport(actor, tournamentId, scoring));
    }

    @GetMapping(RESULTS + "/protocols")
    public List<Protocol> protocols(@ActorId UUID actor) {
        return results.getProtocols(actor).stream().map(Protocol::from).toList();
    }

    @GetMapping(PLAYER + RESULTS)
    public PersonalTournamentResultsDto personal(@ActorId UUID actor) {
        return results.getPersonalResults(actor);
    }

    @GetMapping(DIRECTOR + PLAYERS + PLAYER_ID + RESULTS)
    public PersonalTournamentResultsDto personalByDirector(@ActorId UUID actor, @PathVariable UUID playerId) {
        return results.getPersonalResultsByTd(actor, playerId);
    }
}
