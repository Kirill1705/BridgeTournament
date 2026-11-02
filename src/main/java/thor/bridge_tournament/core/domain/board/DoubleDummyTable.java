package thor.bridge_tournament.core.domain.board;

import thor.bridge_tournament.core.exception.DomainValidationException;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Maximum tricks with open cards, for each declarer and denomination. */
public record DoubleDummyTable(Map<Direction, Tricks> tricks) {
    public DoubleDummyTable {
        if (tricks == null || tricks.size() != 4 || !tricks.keySet().containsAll(List.of(Direction.values()))
                || tricks.values().stream().anyMatch(Objects::isNull)) {
            throw new DomainValidationException("Таблица взяток должна содержать все четыре стороны N, E, S, W");
        }
        tricks = Map.copyOf(tricks);
    }

    public record Tricks(int clubs, int diamonds, int hearts, int spades, int noTrump) {
        public Tricks {
            if (Arrays.stream(new int[]{clubs, diamonds, hearts, spades, noTrump}).anyMatch(value -> value < 0 || value > 13)) {
                throw new DomainValidationException("Количество взяток на открытых картах должно быть от 0 до 13");
            }
        }
    }
}
