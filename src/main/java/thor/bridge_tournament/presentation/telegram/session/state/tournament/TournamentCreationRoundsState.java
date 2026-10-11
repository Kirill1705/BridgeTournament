package thor.bridge_tournament.presentation.telegram.session.state.tournament;

import lombok.AllArgsConstructor;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.session.SessionWithState;
import thor.bridge_tournament.presentation.telegram.session.state.SessionState;

@AllArgsConstructor
public class TournamentCreationRoundsState implements SessionState<TournamentCreationData> {

    @Override
    public void sendInfo(TelegramClient client, long chatId, TournamentCreationData data) throws TelegramApiException {
        SendMessage message = SendMessage.builder()
                .chatId(chatId)
                .text("Введите количество туров")
                .build();
        client.execute(message);
    }

    @Override
    public boolean handle(Update update, TelegramClient client, SessionWithState<TournamentCreationData> session) throws TelegramApiException {
        if (!update.hasMessage() || !update.getMessage().hasText()) {
            return false;
        }
        try {
            int rounds = Integer.parseInt(update.getMessage().getText().strip());
            if (rounds <= 0) {
                throw new NumberFormatException();
            }
            session.getData().setRounds(rounds);
            return true;
        } catch (NumberFormatException e) {
            client.execute(SendMessage.builder().chatId(TelegramUtils.getChatId(update))
                    .text("Количество туров должно быть положительным целым числом. Введите снова.").build());
            return false;
        }
    }
}
