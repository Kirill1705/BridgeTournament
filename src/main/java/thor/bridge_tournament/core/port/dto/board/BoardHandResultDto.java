package thor.bridge_tournament.core.port.dto.board;

import thor.bridge_tournament.core.domain.board.Direction;

public record BoardHandResultDto(Direction restoredDirection, String restoredHand) {
}
