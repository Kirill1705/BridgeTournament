package thor.bridge_tournament.presentation.telegram.session.state.tournament;

import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.presentation.telegram.session.RegisterSession;
import thor.bridge_tournament.presentation.telegram.session.SessionWithState;
import thor.bridge_tournament.presentation.telegram.session.state.SessionState;

public class RegisterPartnerState implements SessionState<TournamentUserSelectionData> {
    private final RegisterSession registration;

    public RegisterPartnerState(Update update, TelegramClient client, TournamentUserSelectionData data) {
        registration = RegisterSession.forPartner(update, client, data::setNewPartner);
    }

    @Override
    public void sendInfo(TelegramClient client, long chatId, TournamentUserSelectionData data) {
        // The nested registration session sends its own prompts.
    }

    @Override
    public boolean handle(Update update, TelegramClient client, SessionWithState<TournamentUserSelectionData> session) throws TelegramApiException {
        if (update.hasCallbackQuery()) {
            client.execute(AnswerCallbackQuery.builder().callbackQueryId(update.getCallbackQuery().getId()).build());
            return false;
        }
        if (!update.hasMessage() || !update.getMessage().hasText()) {
            return false;
        }
        return registration.handleMessage(update, client);
    }
}
