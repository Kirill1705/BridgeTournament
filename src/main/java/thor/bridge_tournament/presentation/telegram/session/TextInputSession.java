package thor.bridge_tournament.presentation.telegram.session;

import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;

public final class TextInputSession implements UserSession {
    private final long chatId;
    private final long telegramId;
    private final Action action;

    public TextInputSession(Update opened, Action action) {
        chatId = TelegramUtils.getChatId(opened);
        telegramId = TelegramUtils.getUser(opened).getId();
        this.action = action;
    }

    @Override
    public boolean handleMessage(Update update, TelegramClient client) {
        if (!update.hasMessage() || !update.getMessage().hasText() || TelegramUtils.getChatId(update) != chatId
                || TelegramUtils.getUser(update).getId() != telegramId) return false;
        try {
            try {
                action.accept(update.getMessage().getText(), client);
                return true;
            } catch (DomainValidationException error) {
                TournamentMessages.send(client, chatId, error.getMessage());
                return false;
            }
        } catch (TelegramApiException error) {
            throw new IllegalStateException(error);
        }
    }

    @FunctionalInterface
    public interface Action {
        void accept(String input, TelegramClient client) throws TelegramApiException;
    }
}
