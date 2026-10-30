package thor.bridge_tournament.presentation.telegram.exception;

public class TelegramAdminAccessException extends RuntimeException {
    public TelegramAdminAccessException() {
        super("Эта команда доступна только администраторам бота.");
    }
}
