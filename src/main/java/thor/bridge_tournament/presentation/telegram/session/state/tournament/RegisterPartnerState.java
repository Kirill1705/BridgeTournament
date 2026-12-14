package thor.bridge_tournament.presentation.telegram.session.state.tournament;

import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.presentation.telegram.session.RegisterSession;
import thor.bridge_tournament.presentation.telegram.session.SessionWithState;
import thor.bridge_tournament.presentation.telegram.session.state.SessionState;

import java.util.UUID;
import java.util.function.Consumer;

public class RegisterPartnerState implements SessionState<TournamentUserSelectionData> {
    private final RegisterSession registration;
    private final SessionState<TournamentUserSelectionData> next;

    public RegisterPartnerState(Update update, TelegramClient client, TournamentUserSelectionData data) {
        this(update, client, data::setNewPartner, null);
    }

    public RegisterPartnerState(Update update, TelegramClient client, Consumer<UserDto> accept,
                                SessionState<TournamentUserSelectionData> next) {
        registration = RegisterSession.forPartner(update, client, accept);
        this.next = next;
    }

    public static String newCallback() {
        return "register-partner:" + UUID.randomUUID();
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
        if (!registration.handleMessage(update, client)) return false;
        if (next != null && !session.getData().isComplete()) {
            session.updateState(next);
            return false;
        }
        return true;
    }
}
