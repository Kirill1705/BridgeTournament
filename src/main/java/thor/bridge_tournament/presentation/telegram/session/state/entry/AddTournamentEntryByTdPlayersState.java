package thor.bridge_tournament.presentation.telegram.session.state.entry;

import lombok.RequiredArgsConstructor;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentPlayers;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;
import thor.bridge_tournament.presentation.telegram.session.SessionWithState;
import thor.bridge_tournament.presentation.telegram.session.state.SessionState;
import thor.bridge_tournament.presentation.telegram.session.state.entry.data.AddEntryData;
import thor.bridge_tournament.presentation.telegram.session.state.tournament.UserSelectionButtons;

import java.util.List;
import java.util.UUID;

@RequiredArgsConstructor
public class AddTournamentEntryByTdPlayersState implements SessionState<AddEntryData> {
    private final TournamentService tournaments;
    private final UUID tdId;
    private UserSelectionButtons buttons = new UserSelectionButtons();
    private TournamentPlayers participantsForReply;

    @Override
    public void sendInfo(TelegramClient client, long chatId, AddEntryData data) throws TelegramApiException {
        String prompt = data.getFirstPairPlayer() == null
                ? "Судейский ввод или перезапись результата. Выберите любого игрока первой пары.\n"
                + "Для новой встречи в турнире без движения первая выбранная пара — NS, вторая — EW; у существующей встречи стороны сохраняются."
                : "Первая пара выбрана по игроку " + TournamentMessages.user(data.getFirstPairPlayer())
                + ".\nВыберите любого игрока пары оппонентов.";
        TournamentPlayers participants = participantsForReply == null ? tournaments.getAllPlayers(tdId) : participantsForReply;
        // Keep the snapshot only for this reply, including filtering out the selected pair.
        participantsForReply = null;
        buttons.sendInfo(client, chatId, prompt, candidates(data, participants));
    }

    private List<UserDto> candidates(AddEntryData data, TournamentPlayers participants) {
        List<PairDto> pairs = participants.pairs().stream()
                .filter(pair -> data.getFirstPairPlayer() == null
                        || !pair.firstPlayer().id().equals(data.getFirstPairPlayer().id())
                        && !pair.secondPlayer().id().equals(data.getFirstPairPlayer().id())).toList();
        return TournamentMessages.allPlayers(new TournamentPlayers(List.of(), pairs));
    }

    @Override
    public boolean handle(Update update, TelegramClient client, SessionWithState<AddEntryData> session) throws TelegramApiException {
        AddEntryData data = session.getData();
        if (data.isCancelled()) {
            buttons.handle(update, client, List.of());
            return true;
        }
        TournamentPlayers participants = tournaments.getAllPlayers(tdId);
        UserSelectionButtons.Selection selection = buttons.handle(update, client, candidates(data, participants));
        if (selection.cancelled()) {
            data.setCancelled(true);
            return true;
        }
        if (selection.user() != null) {
            if (data.getFirstPairPlayer() == null) {
                data.setFirstPairPlayer(selection.user());
                buttons = new UserSelectionButtons();
            } else {
                data.setSecondPairPlayer(selection.user());
                session.updateState(new AddEntryBoardIdState());
                return false;
            }
        }
        participantsForReply = participants;
        return false;
    }
}
