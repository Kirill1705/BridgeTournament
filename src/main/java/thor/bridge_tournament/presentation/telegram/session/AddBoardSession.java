package thor.bridge_tournament.presentation.telegram.session;

import lombok.RequiredArgsConstructor;
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.input.BoardService;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.presentation.telegram.PbnFiles;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;
import java.util.UUID;

@RequiredArgsConstructor
public class AddBoardSession implements UserSession {
    private final BoardService boardService;
    private final PbnFiles pbnFiles;
    private final long telegramUserId;
    private final long chatId;
    private final String skip = "board:skip:" + UUID.randomUUID();
    private Integer boardNumber;
    private Integer savedId;

    @Override
    public boolean handleMessage(Update update, TelegramClient client) {
        if (TelegramUtils.getUser(update).getId() != telegramUserId || TelegramUtils.getChatId(update) != chatId) return false;
        try {
            if (update.hasCallbackQuery()) client.execute(AnswerCallbackQuery.builder().callbackQueryId(update.getCallbackQuery().getId()).build());
            if (boardNumber == null) {
                try {
                    boardNumber = update.hasMessage() ? Integer.valueOf(update.getMessage().getText()) : null;
                    if (boardNumber == null || boardNumber <= 0) throw new NumberFormatException();
                } catch (NumberFormatException error) {
                    boardNumber = null;
                    throw new DomainValidationException("Введите положительный целочисленный номер сдачи");
                }
                askForPbn(client);
                return false;
            }
            if (savedId == null) {
                if (update.hasCallbackQuery() && skip.equals(update.getCallbackQuery().getData())) {
                    savedId = boardService.addBoard(boardNumber);
                } else if (update.hasMessage() && update.getMessage().hasDocument()) {
                    savedId = boardService.addBoard(boardNumber, pbnFiles.read(update, client));
                } else {
                    askForPbn(client);
                    return false;
                }
            }
            TournamentMessages.send(client, chatId, "Идентификатор сдачи: " + savedId + ". Его используют для записи результата");
            return true;
        } catch (TelegramApiException error) {
            throw new RuntimeException(error);
        }
    }

    private void askForPbn(TelegramClient client) throws TelegramApiException {
        client.execute(SendMessage.builder().chatId(chatId)
                .text("Пришлите .pbn с раскладом сдачи № " + boardNumber + " или создайте её без расклада. Отмена: /cancel.")
                .replyMarkup(InlineKeyboardMarkup.builder().keyboardRow(new InlineKeyboardRow(
                        InlineKeyboardButton.builder().text("Без расклада").callbackData(skip).build())).build()).build());
    }
}
