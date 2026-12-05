package thor.bridge_tournament.core.exception;

import lombok.Getter;

@Getter
public final class InvalidTrickResultException extends DomainValidationException {
    private final int result;
    private final int minimum;
    private final int maximum;

    public InvalidTrickResultException(int result, int minimum, int maximum) {
        super("Trick result " + result + " is outside [" + minimum + ", " + maximum + "]");
        this.result = result;
        this.minimum = minimum;
        this.maximum = maximum;
    }
}
