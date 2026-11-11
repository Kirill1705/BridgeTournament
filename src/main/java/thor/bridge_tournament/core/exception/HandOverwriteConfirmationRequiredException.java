package thor.bridge_tournament.core.exception;

import lombok.Getter;

@Getter
public class HandOverwriteConfirmationRequiredException extends DomainValidationException {
    private final String previousHand;

    public HandOverwriteConfirmationRequiredException(String previousHand) {
        super("Эта рука уже заполнена. Подтвердите её перезапись.");
        this.previousHand = previousHand;
    }
}
