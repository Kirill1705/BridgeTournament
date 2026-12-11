package thor.bridge_tournament.core.port.input;

import thor.bridge_tournament.core.domain.tournament.CountType;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentChoiceDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentTeamDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TeamBoardProtocolDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TeamTournamentReportDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentProtocolDto;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public interface TournamentTeamService {
    RegistrationOptions registrationOptions(UUID userId, Role role);

    /** Returns the teams whose dissolution still needs confirmation. An empty list means registration succeeded. */
    List<TournamentTeamDto> register(UUID userId, Role role, UUID tournamentId, UUID firstPairId, UUID secondPairId,
                                     String name, Set<UUID> confirmedTeamIds);

    TournamentTeamDto leave(UUID playerId);

    DissolutionOptions dissolutionOptions(UUID directorId);

    TournamentTeamDto dissolve(UUID directorId, UUID tournamentId, UUID teamId);

    UUID resultTournamentId(UUID userId);

    List<TournamentChoiceDto> getTournamentChoices(UUID userId);

    TeamTournamentReportDto getReport(UUID userId, UUID tournamentId, Optional<CountType> scoringOverride);

    TeamTournamentReportDto getReportIfTeamsEnabled(UUID userId, UUID tournamentId, Optional<CountType> scoringOverride);

    Map<UUID, TeamBoardProtocolDto> boardProtocols(TournamentDto tournament, TournamentProtocolDto protocol,
                                                   Set<UUID> viewers);

    enum Role { PLAYER, DIRECTOR }

    record RegistrationOptions(UUID tournamentId, UUID ownPairId, List<PairDto> pairs, boolean teamMovement) {}

    record DissolutionOptions(UUID tournamentId, List<TournamentTeamDto> teams, boolean teamMovement) {}
}
