package thor.bridge_tournament.core.port.dto.movement;

import thor.bridge_tournament.core.domain.board.PairSide;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;

import java.util.List;

public record PairMovementEntryDto(int round, PairDto opponents, Integer table, List<Integer> boards, PairSide pairSide) {
    public static PairMovementEntryDto rest(int round) {
        return new PairMovementEntryDto(round, null, null, List.of(), null);
    }

    public boolean isRest() {
        return opponents == null && table == null;
    }
}
