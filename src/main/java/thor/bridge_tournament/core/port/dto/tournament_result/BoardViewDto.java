package thor.bridge_tournament.core.port.dto.tournament_result;

import java.util.UUID;

public record BoardViewDto(TournamentProtocolDto protocol, UnplayedBoard warning) {
    public record UnplayedBoard(UUID tournamentId, int boardId, int boardNumber) {
    }
}
