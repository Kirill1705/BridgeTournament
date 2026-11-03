package thor.bridge_tournament.core.port.input;

import thor.bridge_tournament.core.port.dto.tournament_result.PairTournamentResultDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentProtocolDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentResultsDto;
import thor.bridge_tournament.core.port.dto.tournament_result.PersonalTournamentResultsDto;

import java.util.List;
import java.util.UUID;

public interface TournamentResultService {
    List<PairTournamentResultDto> getRanks(UUID userId);

    TournamentResultsDto getResults(UUID userId);

    List<TournamentProtocolDto> getProtocols(UUID userId);

    PersonalTournamentResultsDto getPersonalResults(UUID playerId);

    PersonalTournamentResultsDto getPersonalResultsByTd(UUID tdId, UUID playerId);
}
