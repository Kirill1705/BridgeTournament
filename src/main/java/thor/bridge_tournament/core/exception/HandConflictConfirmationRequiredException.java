package thor.bridge_tournament.core.exception;

import lombok.Getter;
import thor.bridge_tournament.core.port.dto.board.BoardHandConflictDto;

@Getter
public class HandConflictConfirmationRequiredException extends DomainValidationException {
    private final BoardHandConflictDto conflict;

    public HandConflictConfirmationRequiredException(BoardHandConflictDto conflict) {
        super("Введённая рука конфликтует с уже записанными руками.");
        this.conflict = conflict;
    }
}
