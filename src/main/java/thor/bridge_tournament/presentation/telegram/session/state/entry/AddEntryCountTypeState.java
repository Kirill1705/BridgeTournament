package thor.bridge_tournament.presentation.telegram.session.state.entry;

import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.session.SessionWithState;
import thor.bridge_tournament.presentation.telegram.session.state.SessionState;
import thor.bridge_tournament.presentation.telegram.session.state.entry.data.AddEntryData;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

public class AddEntryCountTypeState implements SessionState<AddEntryData> {
    private final List<String> countTypes = List.of("IMP", "MP");
    private final String token = UUID.randomUUID().toString().substring(0, 8) + ":count:";

    @Override
    public void sendInfo(TelegramClient client, long chatId, AddEntryData data) throws TelegramApiException {
        InlineKeyboardMarkup keyboard = InlineKeyboardMarkup.builder()
                .keyboardRow(new InlineKeyboardRow(countTypes.stream().map(type -> InlineKeyboardButton.builder()
                        .text(type).callbackData(token + type).build()).toList()))
                .build();
        SendMessage message = SendMessage.builder()
                .chatId(chatId)
                .text("Выберите способ подсчёта")
                .replyMarkup(keyboard)
                .build();
        client.execute(message);
    }

    @Override
    public boolean handle(Update update, TelegramClient client, SessionWithState<AddEntryData> session) throws TelegramApiException {
        String text;
        if (update.hasCallbackQuery()) {
            client.execute(AnswerCallbackQuery.builder().callbackQueryId(update.getCallbackQuery().getId()).build());
            String value = update.getCallbackQuery().getData();
            if (value == null || !value.startsWith(token)) {
                return false;
            }
            text = value.substring(token.length());
        } else {
            if (!update.hasMessage() || !update.getMessage().hasText()) {
                return false;
            }
            text = update.getMessage().getText().strip().toUpperCase(Locale.ROOT);
        }
        if (!countTypes.contains(text)) {
            SendMessage message = SendMessage.builder()
                    .chatId(TelegramUtils.getChatId(update))
                    .text("Такой способ подсчёта не поддерживается. Используйте кнопки под сообщением")
                    .build();
            client.execute(message);
            return false;
        }
        session.getData().setCountType(text);
        session.updateState(new AddEntryBoardIdState());
        return false;
    }
}
