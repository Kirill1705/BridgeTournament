package thor.bridge_tournament.presentation.telegram.session;

import lombok.RequiredArgsConstructor;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.input.BoardDealService;
import thor.bridge_tournament.presentation.telegram.PbnFiles;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;

import java.util.UUID;

@RequiredArgsConstructor
public class AddPbnSession implements UserSession {
    private final BoardDealService service;
    private final PbnFiles files;
    private final UUID tdId;
    private final long telegramUserId;
    private final long chatId;
    private Integer imported;

    @Override
    public boolean handleMessage(Update update, TelegramClient client) {
        if (TelegramUtils.getUser(update).getId() != telegramUserId || TelegramUtils.getChatId(update) != chatId) return false;
        if (update.hasCallbackQuery()) return false;
        if (imported == null) imported = service.addPbn(tdId, files.read(update, client));
        try {
            TournamentMessages.send(client, chatId, "Раскладов заполнено или обновлено: " + imported + ".");
            return true;
        } catch (TelegramApiException error) {
            throw new RuntimeException(error);
        }
    }
}
