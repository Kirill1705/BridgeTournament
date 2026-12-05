package thor.bridge_tournament.core.exception;

import lombok.Getter;

@Getter
public final class PbnBoardFormatException extends DomainValidationException {
    private final int boardNumber;
    private final DomainValidationException problem;

    public PbnBoardFormatException(int boardNumber, DomainValidationException problem) {
        super("Invalid PBN data on board " + boardNumber);
        initCause(problem);
        this.boardNumber = boardNumber;
        this.problem = problem;
    }
}
