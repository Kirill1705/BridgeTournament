package thor.bridge_tournament.presentation.telegram.session;

import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;
import thor.bridge_tournament.core.domain.card.Card;
import thor.bridge_tournament.core.domain.card.CardNominal;
import thor.bridge_tournament.core.domain.card.CardSuit;
import thor.bridge_tournament.core.domain.card.Hand;
import thor.bridge_tournament.presentation.telegram.HandPhotos;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

public record PhotoHandReview(String requestId, Hand hand, Map<Card, Double> confidence, double threshold,
                              boolean corrected, Edit edit) {
    public static final String CONFIRM = "photo-ok";
    public static final String CANCEL = "cancel";
    public static final String RETRY = "photo-retry";
    public static final String EDIT = "photo-edit";
    private static final String BACK = "back";
    private static final List<CardSuit> SUITS = List.of(CardSuit.SPADES, CardSuit.HEARTS, CardSuit.DIAMONDS, CardSuit.CLUBS);

    public PhotoHandReview(String requestId, HandPhotos.Recognition result, double threshold) {
        this(requestId, result.hand(), result.confidence(), threshold, false, null);
    }

    public boolean isEditing() {
        return edit != null;
    }

    public PhotoHandReview choose(String value) {
        if (edit == null) return EDIT.equals(value) ? withEdit(new Edit(null, null)) : this;
        if (BACK.equals(value)) {
            if (edit.suit() != null) return withEdit(new Edit(edit.card(), null));
            return withEdit(edit.card() == null ? null : new Edit(null, null));
        }
        if (edit.card() == null) {
            return hand.cards().stream().filter(card -> card.toName().equals(value))
                    .findFirst().map(card -> withEdit(new Edit(card, null))).orElse(this);
        }
        if (edit.suit() == null) {
            return SUITS.stream().filter(suit -> suit.toStandardName().equals(value) && !availableRanks(suit).isEmpty())
                    .findFirst().map(suit -> withEdit(new Edit(edit.card(), suit))).orElse(this);
        }
        return availableRanks(edit.suit()).stream().filter(rank -> rank.toStandardName().equals(value))
                .findFirst().map(rank -> replace(new Card(rank, edit.suit()))).orElse(this);
    }

    public String text() {
        String handText = formatHand();
        if (edit != null) {
            String prompt;
            if (edit.card() == null) prompt = "Выберите карту, которую нужно заменить.";
            else if (edit.suit() == null) prompt = "Вместо " + formatCard(edit.card()) + " выберите масть новой карты.";
            else prompt = "Вместо " + formatCard(edit.card()) + " выберите номинал " + symbol(edit.suit()) + ".";
            return "Редактирование руки\n" + handText + "\n\n" + prompt;
        }
        String uncertainCards = confidence.entrySet().stream().filter(entry -> entry.getValue() < threshold)
                .sorted(Map.Entry.<Card, Double>comparingByValue().thenComparing(entry -> entry.getKey().toName()))
                .map(entry -> formatCard(entry.getKey())).collect(Collectors.joining(", "));
        String attention = uncertainCards.isEmpty() ? "" : "\n\nОсобенно обратите внимание на: " + uncertainCards;
        return (corrected ? "Исправленная рука\n" : "Распознанная рука\n") + handText + attention
                + "\n\nПроверьте карты перед сохранением.";
    }

    public InlineKeyboardMarkup keyboard(String token) {
        List<InlineKeyboardButton> buttons = new ArrayList<>();
        if (edit == null) {
            buttons.add(button(token, "Верно", CONFIRM));
            buttons.add(button(token, "Отмена", CANCEL));
            buttons.add(button(token, "Повторить ввод", RETRY));
            buttons.add(button(token, "Редактировать", EDIT));
        } else {
            if (edit.card() == null) {
                hand.cards().stream().sorted(Comparator.comparing(Card::suit).thenComparing(Card::nominal).reversed())
                        .forEach(card -> buttons.add(button(token, formatCard(card), card.toName())));
            } else if (edit.suit() == null) {
                SUITS.stream().filter(suit -> !availableRanks(suit).isEmpty())
                        .forEach(suit -> buttons.add(button(token, symbol(suit), suit.toStandardName())));
            } else {
                availableRanks(edit.suit()).forEach(rank -> buttons.add(button(token, rank.toStandardName(), rank.toStandardName())));
            }
            buttons.add(button(token, "Назад", BACK));
        }
        List<InlineKeyboardRow> rows = new ArrayList<>();
        for (int i = 0; i < buttons.size(); i += 2) {
            InlineKeyboardRow row = new InlineKeyboardRow();
            row.addAll(buttons.subList(i, Math.min(i + 2, buttons.size())));
            rows.add(row);
        }
        return InlineKeyboardMarkup.builder().keyboard(rows).build();
    }

    private List<CardNominal> availableRanks(CardSuit suit) {
        return Arrays.stream(CardNominal.values()).sorted(Comparator.reverseOrder())
                .filter(rank -> !hand.cards().contains(new Card(rank, suit))).toList();
    }

    private PhotoHandReview replace(Card replacement) {
        Set<Card> cards = new HashSet<>(hand.cards());
        cards.remove(edit.card());
        cards.add(replacement);
        Map<Card, Double> remainingScores = new HashMap<>(confidence);
        remainingScores.remove(edit.card());
        return new PhotoHandReview(requestId, new Hand(cards), Map.copyOf(remainingScores), threshold, true, null);
    }

    private PhotoHandReview withEdit(Edit value) {
        return new PhotoHandReview(requestId, hand, confidence, threshold, corrected, value);
    }

    private String formatHand() {
        String[] suits = hand.toPbn().split("\\.", -1);
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < suits.length; i++) {
            if (i > 0) result.append('\n');
            result.append(symbol(SUITS.get(i))).append(' ').append(suits[i].isEmpty() ? "—" : suits[i].replace("T", "10"));
        }
        return result.toString();
    }

    private String formatCard(Card card) {
        return card.nominal().toStandardName() + symbol(card.suit());
    }

    private String symbol(CardSuit suit) {
        return switch (suit) {
            case SPADES -> "♠";
            case HEARTS -> "♥";
            case DIAMONDS -> "♦";
            case CLUBS -> "♣";
        };
    }

    private InlineKeyboardButton button(String token, String text, String value) {
        return InlineKeyboardButton.builder().text(text).callbackData(token + value).build();
    }

    public record Edit(Card card, CardSuit suit) {
    }
}
