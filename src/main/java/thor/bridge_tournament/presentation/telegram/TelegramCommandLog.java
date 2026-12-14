package thor.bridge_tournament.presentation.telegram;

import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.api.objects.message.MaybeInaccessibleMessage;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.service.access.OperationLogContext;
import thor.bridge_tournament.presentation.telegram.exception.CommandNotFoundException;
import thor.bridge_tournament.presentation.telegram.exception.TelegramAdminAccessException;

import java.util.UUID;

@Slf4j
public final class TelegramCommandLog {
    private TelegramCommandLog() {}

    public static String failureOutcome(Throwable error) {
        return error instanceof DomainValidationException || error instanceof CommandNotFoundException
                || error instanceof TelegramAdminAccessException ? "rejected" : "failed";
    }

    public static void write(Update update, UUID userId, String command, String outcome, Throwable error) {
        User sender = TelegramUtils.getUser(update);
        MaybeInaccessibleMessage message = update.hasCallbackQuery() ? update.getCallbackQuery().getMessage() : update.getMessage();
        Long chatId = message == null || message.getChat() == null ? null : message.getChatId();
        String failure = error == null ? "-" : error.getClass().getSimpleName() + ": " + error.getMessage();
        log.info("command={} telegram_user_id={} username={} user_id={} chat_id={} outcome={} error={} operation_id={} update_id={}",
                clean(command), sender == null ? null : sender.getId(), sender == null ? null : sender.getUserName(),
                userId, chatId, outcome, clean(failure), MDC.get(OperationLogContext.ID), update.getUpdateId());
    }

    private static String clean(String value) {
        return value == null ? "-" : TournamentMessages.shorten(value.replaceAll("[\\p{Cntrl}]", " "), 300);
    }
}
