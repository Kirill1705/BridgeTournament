package thor.bridge_tournament.presentation.telegram.exception;

import org.apache.commons.lang3.NotImplementedException;
import org.springframework.stereotype.Component;
import thor.bridge_tournament.core.exception.BoardAnalysisException;
import thor.bridge_tournament.core.exception.DomainException;
import thor.bridge_tournament.presentation.DomainErrorMessages;

@Component
public class ExceptionHandler {
    public String handle(Exception exception) {
        return switch (exception) {
            case BoardAnalysisException e -> e.getMessage();
            case TelegramAdminAccessException e -> e.getMessage();
            case NotImplementedException e -> "Эта функция пока что не реализована";
            case DomainException e -> DomainErrorMessages.describe(e);
            default -> "Не удалось выполнить операцию. Попробуйте ещё раз.";
        };
    }
}
