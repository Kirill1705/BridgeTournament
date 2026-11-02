package thor.bridge_tournament.presentation.telegram.session.state.register;

import lombok.AllArgsConstructor;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.domain.player.User;
import thor.bridge_tournament.presentation.telegram.session.SessionWithState;
import thor.bridge_tournament.presentation.telegram.session.state.SessionState;

@AllArgsConstructor
public class NameRegisterState implements SessionState<RegisterStateData> {

    @Override
    public void sendInfo(TelegramClient client, long chatId, RegisterStateData data) throws TelegramApiException {
        SendMessage message = SendMessage.builder()
                .chatId(chatId)
                .text(data.isPartner() ? "Введите настоящее имя партнёра одним словом, например: Иван."
                        : "Введите ваше настоящее имя одним словом, например: Иван.")
                .build();
        client.execute(message);
    }

    @Override
    public boolean handle(Update update, TelegramClient client, SessionWithState<RegisterStateData> session) throws TelegramApiException {
        String text = update.getMessage().getText().strip();
        if (text.isEmpty()) {
            return false;
        }
        session.getData().setName(User.requireSingleWordName(text));
        session.updateState(new SurnameRegisterState());
        return false;
    }
}
