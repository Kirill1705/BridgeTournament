package thor.bridge_tournament.core.exception;

import lombok.Getter;

@Getter
public final class InvalidBoardNumberException extends DomainValidationException {
    private final int boardNumber;

    public InvalidBoardNumberException(int boardNumber) {
        super("Invalid board number: " + boardNumber);
        this.boardNumber = boardNumber;
    }
}
