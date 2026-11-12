package thor.bridge_tournament.core.port.output;

import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.board.BoardAnalysisRequestDto;

import java.util.UUID;

/** Requests calculation without waiting for its result. */
public interface BoardAnalysisCalculator {
    void request(BoardAnalysisRequestDto request);

    default void request(UUID tournamentId, BoardDto board) {
        request(new BoardAnalysisRequestDto(tournamentId, board, null));
    }
}
