package thor.bridge_tournament.presentation.telegram.session.state.entry;

import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.domain.board.PairSide;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.presentation.telegram.session.SessionWithState;
import thor.bridge_tournament.presentation.telegram.session.state.SessionState;
import thor.bridge_tournament.presentation.telegram.session.state.entry.data.AddEntryData;

import java.util.List;
import java.util.UUID;

public class AddTournamentEntryPairSideState implements SessionState<AddEntryData> {
    private final List<UserDto> opponents;
    private final String token = UUID.randomUUID().toString().substring(0, 8) + ":side:";

    public AddTournamentEntryPairSideState(List<UserDto> opponents) {
        this.opponents = opponents;
    }

    @Override
    public void sendInfo(TelegramClient client, long chatId, AddEntryData data) throws TelegramApiException {
        var keyboard = InlineKeyboardMarkup.builder().keyboardRow(new InlineKeyboardRow(
                InlineKeyboardButton.builder().text("NS").callbackData(token + "NS").build(),
                InlineKeyboardButton.builder().text("EW").callbackData(token + "EW").build()))
                .keyboardRow(new InlineKeyboardRow(InlineKeyboardButton.builder().text("Отмена").callbackData(token + "cancel").build())).build();
        client.execute(SendMessage.builder().chatId(chatId).text("Турнир без движения. Выберите сторону своей пары.\n"
                + "Соперники займут противоположную сторону. Для исправления ранее введённого результата выберите прежнюю сторону.\nОтмена: /cancel.")
                .replyMarkup(keyboard).build());
    }

    @Override
    public boolean handle(Update update, TelegramClient client, SessionWithState<AddEntryData> session) throws TelegramApiException {
        if (!update.hasCallbackQuery()) {
            return false;
        }
        var callback = update.getCallbackQuery();
        client.execute(AnswerCallbackQuery.builder().callbackQueryId(callback.getId()).build());
        String value = callback.getData();
        if ((token + "cancel").equals(value)) {
            session.getData().setCancelled(true);
            return true;
        }
        if (!(token + "NS").equals(value) && !(token + "EW").equals(value)) {
            return false;
        }
        session.getData().setPairSide(value.equals(token + "NS") ? PairSide.NS : PairSide.EW);
        session.updateState(new AddTournamentEntryOpponentState(opponents));
        return false;
    }
}
