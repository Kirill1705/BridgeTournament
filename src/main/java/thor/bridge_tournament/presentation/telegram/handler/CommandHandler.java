package thor.bridge_tournament.presentation.telegram.handler;

import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.presentation.telegram.session.UserSession;
import thor.bridge_tournament.presentation.telegram.TelegramCommand;
import thor.bridge_tournament.presentation.telegram.TournamentMenu;

import java.util.Optional;
import java.util.UUID;

public interface CommandHandler {
    public default boolean canHandle(String command) {
        TelegramCommand action = getCommand();
        return !TournamentMenu.isSubcommand(action) && action.matches(command);
    }

    public Optional<UserSession> handle(Update update, TelegramClient telegramClient, UUID userId) throws TelegramApiException;

    public TelegramCommand getCommand();

    public default String getName() {
        return getCommand().getName();
    }

    public String getDescription();
}
