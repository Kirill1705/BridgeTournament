package thor.bridge_tournament.core.mapping;

import thor.bridge_tournament.core.domain.board.Deal;
import thor.bridge_tournament.core.domain.board.Direction;
import thor.bridge_tournament.core.domain.card.Hand;
import thor.bridge_tournament.core.port.dto.board.DealDto;

import java.util.EnumMap;
import java.util.HashMap;

public final class DealMapper {
    private DealMapper() {}

    public static Deal fromDto(DealDto dto) {
        if (dto == null) return null;
        var hands = new EnumMap<Direction, Hand>(Direction.class);
        dto.hands().forEach((side, hand) -> hands.put(Direction.valueOf(side), Hand.fromPbn(hand)));
        return new Deal(hands);
    }

    public static DealDto toDto(Deal deal) {
        if (deal == null) return null;
        var hands = new HashMap<String, String>();
        deal.hands().forEach((side, hand) -> hands.put(side.name(), hand.toPbn()));
        return new DealDto(hands);
    }
}
