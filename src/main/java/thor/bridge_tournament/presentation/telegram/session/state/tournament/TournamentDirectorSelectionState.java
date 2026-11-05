package thor.bridge_tournament.presentation.telegram.session.state.tournament;

import lombok.RequiredArgsConstructor;
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.input.UserService;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;
import thor.bridge_tournament.presentation.telegram.session.SessionWithState;
import thor.bridge_tournament.presentation.telegram.session.state.SessionState;

import java.util.UUID;

@RequiredArgsConstructor
public class TournamentDirectorSelectionState implements SessionState<TournamentUserSelectionData> {
    private final TournamentService tournaments;
    private final UserService users;
    private final UUID directorId;
    private final UserLookupInput lookup = new UserLookupInput();

    @Override
    public void sendInfo(TelegramClient client, long chatId, TournamentUserSelectionData data) throws TelegramApiException {
        lookup.sendInfo(client, chatId, "Укажите нового судью вашего турнира. Предварительное участие в турнире не требуется.");
    }

    @Override
    public boolean handle(Update update, TelegramClient client, SessionWithState<TournamentUserSelectionData> session) throws TelegramApiException {
        TournamentUserSelectionData data = session.getData();
        if (data.isComplete()) {
            if (update.hasCallbackQuery()) {
                client.execute(AnswerCallbackQuery.builder().callbackQueryId(update.getCallbackQuery().getId()).build());
            }
            return true;
        }
        UserSelectionButtons.Selection selection = lookup.handle(update, client, users);
        if (selection.cancelled()) {
            data.setCancelled(true);
            return true;
        }
        UserDto selected = selection.user();
        if (selected == null) {
            return false;
        }
        if (tournaments.getTds(directorId).stream().anyMatch(user -> user.id().equals(selected.id()))) {
            TournamentMessages.send(client, TelegramUtils.getChatId(update), "Этот пользователь уже является судьёй вашего турнира. Укажите другого.");
            return false;
        }
        lookup.reset();
        data.getSelected().add(selected);
        return true;
    }
}
