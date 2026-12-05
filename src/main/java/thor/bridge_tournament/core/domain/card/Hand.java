package thor.bridge_tournament.core.domain.card;

import thor.bridge_tournament.core.exception.InvalidHandException;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public record Hand(Set<Card> cards) {
    private static final List<CardSuit> SUITS = List.of(CardSuit.SPADES, CardSuit.HEARTS, CardSuit.DIAMONDS, CardSuit.CLUBS);

    public Hand {
        if (cards == null || cards.size() != 13 || cards.stream().anyMatch(card -> card == null || card.nominal() == null || card.suit() == null)) {
            throw new InvalidHandException(InvalidHandException.Reason.CARD_COUNT);
        }
        cards = Set.copyOf(cards);
    }

    public static Hand fromPbn(String value) {
        if (value == null) throw new InvalidHandException(InvalidHandException.Reason.MISSING);
        String[] suits = value.toUpperCase(Locale.ROOT).split("\\.", -1);
        if (suits.length != 4) throw new InvalidHandException(InvalidHandException.Reason.SUITS);
        var cards = new HashSet<Card>();
        for (int i = 0; i < suits.length; i++) {
            for (char rank : suits[i].toCharArray()) {
                if ("AKQJT98765432".indexOf(rank) < 0) throw new InvalidHandException(InvalidHandException.Reason.INVALID_RANK, String.valueOf(rank));
                var card = new Card(rank == 'T' ? CardNominal.TEN : CardNominal.fromName(String.valueOf(rank)), SUITS.get(i));
                if (!cards.add(card)) throw new InvalidHandException(InvalidHandException.Reason.DUPLICATE_CARD, card.toName());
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
