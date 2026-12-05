package thor.bridge_tournament.core.exception;

import lombok.Getter;

@Getter
public final class InvalidHandException extends DomainValidationException {
    private final Reason reason;
    private final String card;

    public InvalidHandException(Reason reason) {
        this(reason, null);
    }

    public InvalidHandException(Reason reason, String card) {
        super("Invalid hand: " + reason + (card == null ? "" : " (" + card + ")"));
        this.reason = reason;
        this.card = card;
    }

    public enum Reason { CARD_COUNT, MISSING, SUITS, INVALID_RANK, DUPLICATE_CARD }
}
