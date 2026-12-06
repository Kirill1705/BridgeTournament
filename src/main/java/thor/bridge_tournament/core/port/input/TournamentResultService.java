package thor.bridge_tournament.core.port.input;

import thor.bridge_tournament.core.domain.tournament.CountType;
import thor.bridge_tournament.core.port.dto.tournament.TournamentChoiceDto;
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

    TournamentResultsDto getResults(UUID userId, UUID tournamentId);

    TournamentReportDto getReport(UUID userId, Optional<CountType> scoringOverride);

    TournamentReportDto getReport(UUID userId, UUID tournamentId, Optional<CountType> scoringOverride);

    List<TournamentChoiceDto> getTournamentChoices(UUID userId);

    List<TournamentProtocolDto> getProtocols(UUID userId);

    PersonalTournamentResultsDto getPersonalResults(UUID playerId);

    PersonalTournamentResultsDto getPersonalResultsByTd(UUID tdId, UUID playerId);
}
