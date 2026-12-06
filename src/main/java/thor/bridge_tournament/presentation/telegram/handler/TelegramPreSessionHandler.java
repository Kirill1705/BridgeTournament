package thor.bridge_tournament.presentation.telegram.handler;

import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;

/** Handles updates belonging to an independent flow without interrupting an active bot session. */
public interface TelegramPreSessionHandler {
    boolean canHandle(Update update);

    void handle(Update update, TelegramClient client) throws TelegramApiException;
}
