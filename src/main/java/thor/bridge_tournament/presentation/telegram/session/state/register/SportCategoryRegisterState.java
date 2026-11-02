package thor.bridge_tournament.presentation.telegram.session.state.register;

import lombok.AllArgsConstructor;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.session.SessionWithState;
import thor.bridge_tournament.presentation.telegram.session.state.SessionState;

@AllArgsConstructor
public class SportCategoryRegisterState implements SessionState<RegisterStateData> {

    @Override
    public void sendInfo(TelegramClient client, long chatId, RegisterStateData data) throws TelegramApiException {
        SendMessage message = SendMessage.builder()
                .chatId(chatId)
                .text((data.isPartner() ? "Введите спортивный разряд партнёра" : "Введите ваш спортивный разряд")
                        + " от -5 до 5. Если не хотите указывать, напишите -")
                .build();
        client.execute(message);
    }

    @Override
    public boolean handle(Update update, TelegramClient client, SessionWithState<RegisterStateData> session) throws TelegramApiException {
        String text = update.getMessage().getText().trim();
        if (text.equals("-")) {
            session.getData().setSportCategory(null);
            return true;
        }
        try {
            double category = Double.parseDouble(text);
            if (!Double.isFinite(category) || category < -5 || category > 5) {
                throw new NumberFormatException();
            }
            session.getData().setSportCategory(category);
        } catch (NumberFormatException _) {
            SendMessage message = SendMessage.builder()
                    .chatId(TelegramUtils.getChatId(update))
                    .text("Требуется число от -5 до 5 или -")
                    .build();
            client.execute(message);
            return false;
        }
        return true;
    }
}
