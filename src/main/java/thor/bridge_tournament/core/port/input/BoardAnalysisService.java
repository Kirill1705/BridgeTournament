package thor.bridge_tournament.core.port.input;

import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.board.DoubleDummyDto;
import thor.bridge_tournament.core.port.dto.board.BoardAnalysisRequestDto;

import java.util.UUID;

/** Receives the outcome of a calculation for a previously saved deal. */
public interface BoardAnalysisService {
    void save(BoardAnalysisRequestDto request, DoubleDummyDto analysis);

    void reportFailure(BoardAnalysisRequestDto request, String reason);

    default void save(UUID tournamentId, BoardDto expectedBoard, DoubleDummyDto analysis) {
        save(new BoardAnalysisRequestDto(tournamentId, expectedBoard, null), analysis);
    }

    default void reportFailure(UUID tournamentId, BoardDto expectedBoard, String reason) {
        reportFailure(new BoardAnalysisRequestDto(tournamentId, expectedBoard, null), reason);
    }
}
