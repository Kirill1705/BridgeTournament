package thor.bridge_tournament.core.domain.board;

import thor.bridge_tournament.core.domain.card.Hand;
import thor.bridge_tournament.core.domain.card.Card;
import thor.bridge_tournament.core.domain.card.CardNominal;
import thor.bridge_tournament.core.domain.card.CardSuit;
import thor.bridge_tournament.core.exception.DomainValidationException;

import java.util.Map;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Collections;
import java.util.Objects;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

public record Deal(Map<Direction, Hand> hands) {
    public Deal {
        if (hands == null || hands.isEmpty() || hands.keySet().stream().anyMatch(Objects::isNull)
                || hands.values().stream().anyMatch(Objects::isNull)) {
            throw new DomainValidationException("Расклад должен содержать хотя бы одну руку N, E, S или W");
        }
        if (hands.values().stream().flatMap(hand -> hand.cards().stream()).distinct().count() != 13L * hands.size()) {
            throw new DomainValidationException("Одна и та же карта не может находиться в разных руках расклада");
        }
        hands = Map.copyOf(hands);
    }

    public Deal withHand(Direction direction, Hand hand) {
        var updated = new EnumMap<Direction, Hand>(Direction.class);
        updated.putAll(hands);
        updated.put(direction, hand);
        return new Deal(updated);
    }

    public Set<Direction> conflictingHands(Direction direction, Hand hand) {
        Set<Direction> conflicts = EnumSet.noneOf(Direction.class);
        hands.forEach((side, existing) -> {
            if (side != direction && !Collections.disjoint(existing.cards(), hand.cards())) {
                conflicts.add(side);
            }
        });
        return conflicts;
    }

    public Deal completeMissingHand() {
        if (hands.size() != 3) return this;
        var remaining = new HashSet<Card>();
        for (CardSuit suit : CardSuit.values()) {
            for (CardNominal nominal : CardNominal.values()) remaining.add(new Card(nominal, suit));
        }
        hands.values().forEach(hand -> remaining.removeAll(hand.cards()));
        Direction missing = Arrays.stream(Direction.values()).filter(side -> !hands.containsKey(side)).findFirst().orElseThrow();
        return withHand(missing, new Hand(remaining));
    }
}
