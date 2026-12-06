package thor.bridge_tournament.core.port.dto.board;

import java.util.UUID;

/** A saved deal snapshot; requestedBy is present only for explicit user requests. */
public record BoardAnalysisRequestDto(UUID tournamentId, BoardDto board, UUID requestedBy, UUID jobId) {
    public BoardAnalysisRequestDto(UUID tournamentId, BoardDto board, UUID requestedBy) {
        this(tournamentId, board, requestedBy, null);
    }
}
