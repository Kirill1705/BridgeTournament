package thor.bridge_tournament.presentation.telegram.session.state.entry;

import lombok.RequiredArgsConstructor;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.presentation.telegram.session.SessionWithState;
import thor.bridge_tournament.presentation.telegram.session.state.SessionState;
import thor.bridge_tournament.presentation.telegram.session.state.entry.data.AddEntryData;
import thor.bridge_tournament.presentation.telegram.session.state.tournament.PairSelectionInput;
import thor.bridge_tournament.presentation.telegram.session.state.tournament.SelectionButtons;

import java.util.List;

@RequiredArgsConstructor
public class AddTournamentEntryOpponentState implements SessionState<AddEntryData> {
    private final List<PairDto> opponents;
    private final SessionState<AddEntryData> boardState;
    private final PairSelectionInput buttons = new PairSelectionInput();

    @Override
    public void sendInfo(TelegramClient client, long chatId, AddEntryData data) throws TelegramApiException {
        buttons.sendInfo(client, chatId, "Ваша пара: " + data.getPairSide()
                + ". Сдача " + data.getBoardNumber() + ". Выберите пару соперников.", opponents);
    }

    @Override
    public boolean handle(Update update, TelegramClient client, SessionWithState<AddEntryData> session) throws TelegramApiException {
        SelectionButtons.Selection<PairDto> selection = buttons.handle(update, client, opponents);
        if (selection.cancelled()) {
            session.getData().setCancelled(true);
            return true;
        }
        if (selection.value() == null) {
            return false;
        }
        session.getData().setOpponent(selection.value().firstPlayer());
        session.updateState(new ContractAddEntryState(boardState));
        return false;
    }
}
