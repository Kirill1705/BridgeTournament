package thor.bridge_tournament.core.port.input;

import thor.bridge_tournament.core.port.dto.tournament_result.TournamentProtocolDto;
import thor.bridge_tournament.core.port.dto.tournament_result.BoardViewDto;
import thor.bridge_tournament.core.port.dto.tournament_result.BoardViewDto.UnplayedBoard;

import java.util.UUID;

public interface BoardProtocolService {
    BoardViewDto viewAsCurrentRole(UUID userId, int board, boolean byId, UnplayedBoard acknowledged);

    TournamentProtocolDto getById(UUID userId, int boardId);

    TournamentProtocolDto getById(UUID userId, int boardId, UUID tournamentId);

    TournamentProtocolDto getByIdAsPlayer(UUID userId, int boardId);

    TournamentProtocolDto getByNumber(UUID userId, int boardNumber);

    TournamentProtocolDto getByNumberAsDirector(UUID userId, int boardNumber);
}
