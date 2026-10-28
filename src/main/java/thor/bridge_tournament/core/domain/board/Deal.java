package thor.bridge_tournament.core.domain.board;

import thor.bridge_tournament.core.domain.card.Hand;
import thor.bridge_tournament.core.exception.DomainValidationException;

import java.util.Map;

public record Deal(Map<Direction, Hand> hands) {
    public Deal {
        if (hands == null || hands.size() != 4 || !hands.keySet().containsAll(java.util.List.of(Direction.values()))
                || hands.values().stream().anyMatch(java.util.Objects::isNull)) {
            throw new DomainValidationException("Расклад должен содержать руки всех четырёх сторон N, E, S, W");
        }
        if (hands.values().stream().flatMap(hand -> hand.cards().stream()).distinct().count() != 52) {
            throw new DomainValidationException("В раскладе должны быть все 52 карты без повторений");
        }
        hands = Map.copyOf(hands);
    }
}
