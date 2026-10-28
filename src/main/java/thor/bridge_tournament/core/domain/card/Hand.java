package thor.bridge_tournament.core.domain.card;

import thor.bridge_tournament.core.exception.DomainValidationException;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public record Hand(Set<Card> cards) {
    private static final List<CardSuit> SUITS = List.of(CardSuit.SPADES, CardSuit.HEARTS, CardSuit.DIAMONDS, CardSuit.CLUBS);

    public Hand {
        if (cards == null || cards.size() != 13 || cards.stream().anyMatch(card -> card == null || card.nominal() == null || card.suit() == null)) {
            throw new DomainValidationException("В каждой руке должно быть ровно 13 разных карт");
        }
        cards = Set.copyOf(cards);
    }

    public static Hand fromPbn(String value) {
        if (value == null) throw new DomainValidationException("Не указаны карты руки");
        String[] suits = value.toUpperCase(Locale.ROOT).split("\\.", -1);
        if (suits.length != 4) throw new DomainValidationException("Рука должна содержать четыре масти через точку: пики, червы, бубны, трефы");
        var cards = new HashSet<Card>();
        for (int i = 0; i < suits.length; i++) {
            for (char rank : suits[i].toCharArray()) {
                if ("AKQJT98765432".indexOf(rank) < 0) throw new DomainValidationException("Недопустимое обозначение карты: " + rank);
                var card = new Card(rank == 'T' ? CardNominal.TEN : CardNominal.fromName(String.valueOf(rank)), SUITS.get(i));
                if (!cards.add(card)) throw new DomainValidationException("Карта повторяется в руке: " + card.toName());
            }
        }
        return new Hand(cards);
    }

    public String toPbn() {
        return SUITS.stream().map(suit -> cards.stream().filter(card -> card.suit() == suit)
                .sorted(java.util.Comparator.comparing(Card::nominal).reversed())
                .map(card -> card.nominal() == CardNominal.TEN ? "T" : card.nominal().toStandardName())
                .collect(java.util.stream.Collectors.joining())).collect(java.util.stream.Collectors.joining("."));
    }
}
