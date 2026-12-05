package thor.bridge_tournament.presentation.telegram.session.state.entry;

import lombok.RequiredArgsConstructor;
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageText;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.exception.TournamentEntryConflictException;
import thor.bridge_tournament.core.port.dto.tournament.TournamentEntryConflictDto;
import thor.bridge_tournament.presentation.DomainErrorMessages;
import thor.bridge_tournament.presentation.telegram.session.SessionWithState;
import thor.bridge_tournament.presentation.telegram.session.state.SessionState;
import thor.bridge_tournament.presentation.telegram.session.state.entry.data.AddEntryData;

import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

@RequiredArgsConstructor
public class ConfirmTournamentEntryConflictState implements SessionState<AddEntryData> {
    private final TournamentEntryConflictException conflict;
    private final Consumer<List<TournamentEntryConflictDto>> confirm;
    private final boolean changed;
    private final String token = UUID.randomUUID().toString().substring(0, 8) + ":replace:";

    @Override
    public void sendInfo(TelegramClient client, long chatId, AddEntryData data) throws TelegramApiException {
        InlineKeyboardMarkup keyboard = InlineKeyboardMarkup.builder().keyboardRow(new InlineKeyboardRow(
                InlineKeyboardButton.builder().text("Да").callbackData(token + "yes").build(),
                InlineKeyboardButton.builder().text("Нет").callbackData(token + "no").build())).build();
        client.execute(EditMessageText.builder().chatId(chatId).messageId(data.getMessageId())
                .text(data.toFormattedString()
                        + (changed ? "\n\nКонфликтующие встречи изменились. Проверьте актуальные данные и подтвердите заново." : "")
                        + "\n\n" + DomainErrorMessages.describe(conflict)
                        + "\n\nПродолжить? Результаты перечисленных конфликтующих встреч будут удалены,"
                        + " а ваш результат сохранён для выбранных пар.\nОтмена: /cancel.")
                .replyMarkup(keyboard).build());
    }

    @Override
    public boolean handle(Update update, TelegramClient client, SessionWithState<AddEntryData> session) throws TelegramApiException {
        if (!update.hasCallbackQuery()) {
            return false;
        }
        CallbackQuery callback = update.getCallbackQuery();
        client.execute(AnswerCallbackQuery.builder().callbackQueryId(callback.getId()).build());
        if (callback.getMessage() == null || callback.getMessage().getMessageId() != session.getData().getMessageId()) {
            return false;
        }
        if ((token + "no").equals(callback.getData())) {
            session.getData().setCancelled(true);
            return true;
        }
        if ((token + "yes").equals(callback.getData())) {
            confirm.accept(conflict.getConflicts());
            return true;
        }
        return false;
    }
}
