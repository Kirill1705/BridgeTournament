package thor.bridge_tournament.core.port.dto.board;

import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.domain.board.BoardEntryStatus;

import java.util.UUID;

public record BoardEntryDto(
        UUID id,
        BoardDto board,
        PairDto ns,
        PairDto ew,
        UserDto writer,
        String contract,
        String declarer,
        String lead,
        int result,
        int points,
        BoardEntryStatus status,
        int revision
) {
    public BoardEntryDto(UUID id, BoardDto board, PairDto ns, PairDto ew, UserDto writer, String contract,
                         String declarer, String lead, int result, int points) {
        this(id, board, ns, ew, writer, contract, declarer, lead, result, points, BoardEntryStatus.APPROVED, 0);
    }

    public BoardEntryDto {
        java.util.Objects.requireNonNull(status);
    }
}
