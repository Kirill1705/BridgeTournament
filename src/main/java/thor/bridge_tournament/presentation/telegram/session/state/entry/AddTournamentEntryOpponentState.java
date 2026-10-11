package thor.bridge_tournament.presentation.telegram.session.state.entry;

import lombok.RequiredArgsConstructor;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.presentation.telegram.session.SessionWithState;
import thor.bridge_tournament.presentation.telegram.session.state.SessionState;
import thor.bridge_tournament.presentation.telegram.session.state.entry.data.AddEntryData;
import thor.bridge_tournament.presentation.telegram.session.state.tournament.UserSelectionButtons;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;

import java.util.List;

@RequiredArgsConstructor
public class AddTournamentEntryOpponentState implements SessionState<AddEntryData> {
    private final List<UserDto> opponents;
    private final UserSelectionButtons buttons = new UserSelectionButtons();

    @Override
    public void sendInfo(TelegramClient client, long chatId, AddEntryData data) throws TelegramApiException {
        buttons.sendInfo(client, chatId, "Ваша пара: " + data.getPairSide()
                + ". Выберите любого игрока пары соперников из участников турнира.", TournamentMessages.sortedUsers(opponents));
    }

    @Override
    public boolean handle(Update update, TelegramClient client, SessionWithState<AddEntryData> session) throws TelegramApiException {
        var selection = buttons.handle(update, client, TournamentMessages.sortedUsers(opponents));
        if (selection.cancelled()) {
            session.getData().setCancelled(true);
            return true;
        }
        if (selection.user() == null) {
            return false;
        }
        session.getData().setOpponent(selection.user());
        session.updateState(new AddEntryBoardIdState());
        return false;
    }
}
