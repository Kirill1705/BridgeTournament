package thor.bridge_tournament.core.exception;

import java.util.UUID;

public class BoardResultDeliveryException extends RuntimeException {
    public BoardResultDeliveryException(UUID userId, String message) {
        super("Не удалось отправить результат игроку " + userId + ": " + message);
    }

    public BoardResultDeliveryException(UUID userId, String message, Throwable cause) {
        super("Не удалось отправить результат игроку " + userId + ": " + message, cause);
    }
}
