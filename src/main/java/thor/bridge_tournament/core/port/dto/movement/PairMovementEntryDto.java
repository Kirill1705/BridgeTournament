package thor.bridge_tournament.core.port.dto.movement;

import thor.bridge_tournament.core.port.dto.tournament.PairDto;

import java.util.List;

public record PairMovementEntryDto(int round, PairDto opponents, Integer table, List<Integer> boards) {
    public static PairMovementEntryDto rest(int round) {
        return new PairMovementEntryDto(round, null, null, List.of());
    }

    public boolean isRest() {
        return opponents == null && table == null;
    }
}
