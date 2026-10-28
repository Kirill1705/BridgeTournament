package thor.bridge_tournament.core.exception;

import lombok.Getter;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;

@Getter
public class BoardWithdrawalConfirmationRequiredException extends DomainValidationException {
    private final BoardEntryDto entry;

    public BoardWithdrawalConfirmationRequiredException(BoardEntryDto entry) {
        super("У сдачи уже есть записанный результат. Для удаления требуется подтверждение судьи.");
        this.entry = entry;
    }
}
