package thor.bridge_tournament.presentation.telegram.session.state.tournament;

import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.presentation.telegram.session.SessionWithState;
import thor.bridge_tournament.presentation.telegram.session.state.SessionState;

import java.util.UUID;

public class TournamentCreationMovementState implements SessionState<TournamentCreationData> {
    private final String token = UUID.randomUUID().toString().substring(0, 8) + ":movement:";

    @Override
    public void sendInfo(TelegramClient client, long chatId, TournamentCreationData data) throws TelegramApiException {
        InlineKeyboardMarkup keyboard = InlineKeyboardMarkup.builder().keyboardRow(new InlineKeyboardRow(
                InlineKeyboardButton.builder().text("С движением").callbackData(token + "true").build(),
                InlineKeyboardButton.builder().text("Без движения").callbackData(token + "false").build())).build();
        client.execute(SendMessage.builder().chatId(chatId).text("Как проводить турнир?")
                .replyMarkup(keyboard).build());
    }

    @Override
    public boolean handle(Update update, TelegramClient client, SessionWithState<TournamentCreationData> session) throws TelegramApiException {
        if (!update.hasCallbackQuery()) {
            return false;
        }
        CallbackQuery callback = update.getCallbackQuery();
        client.execute(AnswerCallbackQuery.builder().callbackQueryId(callback.getId()).build());
        String value = callback.getData();
        if (!(token + "true").equals(value) && !(token + "false").equals(value)) {
            return false;
        }
        session.getData().setWithMovement(value.equals(token + "true"));
        session.updateState(new TournamentCreationCountTypeState());
        return false;
    }
}
