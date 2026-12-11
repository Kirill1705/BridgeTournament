package thor.bridge_tournament.presentation.telegram.handler;

import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.presentation.telegram.BoardLookupMode;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.util.Optional;
import java.util.UUID;

public interface BoardLookupHandler extends CommandHandler {
    @Override
    public default Optional<UserSession> handle(Update update, TelegramClient client, UUID userId) throws TelegramApiException {
        return handle(update, client, userId, BoardLookupMode.TOURNAMENT_NUMBER);
    }

    public Optional<UserSession> handle(Update update, TelegramClient client, UUID userId, BoardLookupMode mode)
            throws TelegramApiException;
}
