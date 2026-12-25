package thor.bridge_tournament.core.port.output;

import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.board.BoardAnalysisRequestDto;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.board.OpeningLeadsDto;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Requests calculation without waiting for its result. */
public interface BoardAnalysisCalculator {
    void request(BoardAnalysisRequestDto request);

    /** One transient result for all 13 leads. The deadline includes time in the DDS queue. */
    CompletableFuture<OpeningLeadsDto> openingLeads(BoardEntryDto entry);

    default void request(UUID tournamentId, BoardDto board) {
        request(new BoardAnalysisRequestDto(tournamentId, board, null));
    }
}
