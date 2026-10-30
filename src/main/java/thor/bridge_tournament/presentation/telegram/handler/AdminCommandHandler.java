package thor.bridge_tournament.presentation.telegram.handler;

import lombok.RequiredArgsConstructor;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.presentation.telegram.TelegramAdminAccess;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.exception.TelegramAdminAccessException;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.util.Optional;
import java.util.UUID;

@RequiredArgsConstructor
public abstract class AdminCommandHandler implements CommandHandler {
    private final TelegramAdminAccess admins;

    @Override
    public final Optional<UserSession> handle(Update update, TelegramClient client, UUID userId) {
        admins.requireAdmin(update);
        long actorId = TelegramUtils.getUser(update).getId();
        long chatId = TelegramUtils.getChatId(update);
        UserSession session = createSession(update, client);
        return Optional.of((next, telegram) -> {
            admins.requireAdmin(next);
            if (TelegramUtils.getUser(next).getId() != actorId || TelegramUtils.getChatId(next) != chatId) {
                throw new TelegramAdminAccessException();
            }
            return session.handleMessage(next, telegram);
        });
    }

    protected abstract UserSession createSession(Update update, TelegramClient client);
}
