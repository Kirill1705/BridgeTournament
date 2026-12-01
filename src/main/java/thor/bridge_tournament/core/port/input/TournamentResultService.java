package thor.bridge_tournament.core.port.input;

import thor.bridge_tournament.core.domain.tournament.CountType;
import thor.bridge_tournament.core.port.dto.tournament_result.PairTournamentResultDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentProtocolDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentResultsDto;
import thor.bridge_tournament.core.port.dto.tournament_result.PersonalTournamentResultsDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentReportDto;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TournamentResultService {
    List<PairTournamentResultDto> getRanks(UUID userId);

    TournamentResultsDto getResults(UUID userId);

    TournamentReportDto getReport(UUID userId, Optional<CountType> scoringOverride);

    List<TournamentProtocolDto> getProtocols(UUID userId);

    PersonalTournamentResultsDto getPersonalResults(UUID playerId);

    PersonalTournamentResultsDto getPersonalResultsByTd(UUID tdId, UUID playerId);
}
