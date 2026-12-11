package thor.bridge_tournament.core.port.input;

import thor.bridge_tournament.core.port.dto.tournament.TournamentChoiceDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentProtocolDto;

import java.util.List;
import java.util.UUID;

public interface BoardProtocolService {
    TournamentProtocolDto getById(UUID userId, int boardId);

    TournamentProtocolDto getById(UUID userId, int boardId, UUID tournamentId);

    List<TournamentChoiceDto> getTournamentChoices(UUID userId, int boardId);

    TournamentProtocolDto getByNumber(UUID userId, int boardNumber);

    TournamentProtocolDto getByNumberWithDirectorFallback(UUID userId, int boardNumber);
}
