package thor.bridge_tournament.presentation.telegram.session.state.entry;

import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.input.TournamentEntryOptionsService;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.session.SessionWithState;
import thor.bridge_tournament.presentation.telegram.session.state.SessionState;
import thor.bridge_tournament.presentation.telegram.session.state.entry.data.AddEntryData;
import thor.bridge_tournament.presentation.telegram.session.state.tournament.PairSelectionInput;
import thor.bridge_tournament.presentation.telegram.session.state.tournament.SelectionButtons;

import java.util.List;
import java.util.UUID;

public class FreeTournamentEntryPairsState implements SessionState<AddEntryData> {
    private final TournamentEntryOptionsService options;
    private final UUID tdId;
    private List<PairDto> pairs;
    private final SessionState<AddEntryData> boardState;
    private final boolean correctionOnly;
    private PairSelectionInput input = new PairSelectionInput();

    public FreeTournamentEntryPairsState(TournamentEntryOptionsService options, UUID tdId, List<PairDto> pairs,
                                         SessionState<AddEntryData> boardState, boolean correctionOnly) {
        this.options = options;
        this.tdId = tdId;
        this.pairs = pairs;
        this.boardState = boardState;
        this.correctionOnly = correctionOnly;
    }

    @Override
    public void sendInfo(TelegramClient client, long chatId, AddEntryData data) throws TelegramApiException {
        input.sendInfo(client, chatId, "Сдача " + data.getBoardNumber() + ". " + (data.getFirstPairPlayer() == null
                ? (correctionOnly ? "Выберите пару, чей сохранённый результат нужно исправить."
                    : "Выберите первую пару. В новой встрече она займёт NS, соперники — EW; у ранее созданной встречи стороны сохраняются.")
                : "Выберите пару соперников."), pairs);
    }

    @Override
    public boolean handle(Update update, TelegramClient client, SessionWithState<AddEntryData> session) throws TelegramApiException {
        SelectionButtons.Selection<PairDto> selected = input.handle(update, client, pairs);
        AddEntryData data = session.getData();
        if (selected.cancelled()) {
            data.setCancelled(true);
            return true;
        }
        if (selected.value() == null) {
            return false;
        }
        if (data.getFirstPairPlayer() == null) {
            List<PairDto> opponents = options.getAvailablePairsByTd(tdId, data.getBoardNumber(), selected.value().firstPlayer().id());
            if (opponents.isEmpty()) {
                TournamentMessages.send(client, TelegramUtils.getChatId(update),
                        correctionOnly ? "Для этой пары больше нет сохранённого результата на сдаче. Начните исправление заново."
                                : "В турнире нет другой пары. Добавьте участников и начните ввод заново.");
                return false;
            }
            data.setFirstPairPlayer(selected.value().firstPlayer());
            pairs = opponents;
            input = new PairSelectionInput();
        } else {
            data.setSecondPairPlayer(selected.value().firstPlayer());
            session.updateState(new ContractAddEntryState(boardState));
        }
        return false;
    }
}
