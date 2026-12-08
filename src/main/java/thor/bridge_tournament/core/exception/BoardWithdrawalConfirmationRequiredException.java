package thor.bridge_tournament.core.exception;

import lombok.Getter;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;

@Getter
public class BoardWithdrawalConfirmationRequiredException extends DomainConflictException {
    private final BoardEntryDto entry;
    private final boolean scheduled;

    public BoardWithdrawalConfirmationRequiredException(BoardEntryDto entry) {
        this(entry, true);
    }

    public BoardWithdrawalConfirmationRequiredException(BoardEntryDto entry, boolean scheduled) {
        super("У сдачи уже есть записанный результат. Для удаления требуется подтверждение судьи.");
        this.entry = entry;
        this.scheduled = scheduled;
    }
}
