package thor.bridge_tournament.presentation.telegram.session;

import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.service.access.OperationLogContext;
import thor.bridge_tournament.presentation.telegram.TelegramCommandLog;

import java.util.UUID;

public record AuditedSession(String command, UUID userId, UserSession delegate, String operationId) implements UserSession {
    @Override
    public boolean handleMessage(Update update, TelegramClient client) {
        try (OperationLogContext.Scope scope = OperationLogContext.open(OperationLogContext.TELEGRAM, operationId)) {
            try {
                boolean finished = delegate.handleMessage(update, client);
                if (finished) {
                    boolean cancelled = update.hasCallbackQuery() && update.getCallbackQuery().getData() != null
                            && update.getCallbackQuery().getData().endsWith(":cancel");
                    TelegramCommandLog.write(update, userId, command, cancelled ? "cancelled" : "dialog_completed", null);
                }
                return finished;
            } catch (RuntimeException error) {
                TelegramCommandLog.write(update, userId, command, TelegramCommandLog.failureOutcome(error), error);
                throw error;
            }
        }
    }

    public void cancel(Update update) {
        try (OperationLogContext.Scope scope = OperationLogContext.open(OperationLogContext.TELEGRAM, operationId)) {
            cancel();
            TelegramCommandLog.write(update, userId, command, "cancelled", null);
        }
    }

    @Override
    public boolean useBackgroundWorker(Update update) {
        return delegate.useBackgroundWorker(update);
    }

    @Override
    public void cancel() {
        delegate.cancel();
    }
}
