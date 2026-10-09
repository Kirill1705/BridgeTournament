package thor.bridge_tournament.core.port.dto.tournament_result;

import thor.bridge_tournament.core.port.dto.tournament.TournamentDto;

import java.util.List;

public record TournamentResultsDto(TournamentDto tournament, List<PairTournamentResultDto> ranks) {
}
