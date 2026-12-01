package thor.bridge_tournament.core.port.dto.board;

import thor.bridge_tournament.core.domain.board.Direction;

import java.util.Objects;
import java.util.Set;

public record BoardHandConflictDto(int boardId, DealDto deal, Set<Direction> directions) {
    public BoardHandConflictDto {
        Objects.requireNonNull(deal);
        directions = Set.copyOf(directions);
    }

    public enum Resolution { CLEAR_CONFLICTS, CLEAR_ALL }

    public record Confirmation(BoardHandConflictDto conflict, Resolution resolution) {
        public Confirmation {
            Objects.requireNonNull(conflict);
            Objects.requireNonNull(resolution);
        }
    }
}
