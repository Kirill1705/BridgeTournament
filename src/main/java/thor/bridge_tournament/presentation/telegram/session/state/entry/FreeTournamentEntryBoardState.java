package thor.bridge_tournament.presentation.telegram.session.state.entry;

import lombok.RequiredArgsConstructor;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.input.TournamentEntryOptionsService;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;
import thor.bridge_tournament.presentation.telegram.session.state.SessionState;
import thor.bridge_tournament.presentation.telegram.session.state.entry.data.AddEntryData;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;

import java.util.List;
import java.util.UUID;

@RequiredArgsConstructor
public class FreeTournamentEntryBoardState extends AddEntryBoardIdState {
    private final TournamentEntryOptionsService options;
    private final UUID userId;
    private final boolean director;
    private List<PairDto> pairs;

    @Override
    protected boolean validateBoard(int number, TelegramClient client, long chatId) throws TelegramApiException {
        pairs = director ? options.getAvailablePairsByTd(userId, number, null) : options.getAvailableOpponents(userId, number);
        if (director ? pairs.size() < 2 : pairs.isEmpty()) {
            TournamentMessages.send(client, chatId, director ? "В турнире должно быть хотя бы две пары для ввода результата."
                    : "Для этой сдачи нет доступных пар: результат уже введён или нет свободных соперников."
                    + " Для исправления последнего ввода используйте /fix. Можно ввести другой номер сдачи.");
            return false;
        }
        return true;
    }

    @Override
    protected SessionState<AddEntryData> nextState(AddEntryData data) {
        data.setFirstPairPlayer(null);
        data.setSecondPairPlayer(null);
        data.setOpponent(null);
        data.setPairSide(null);
        return director ? new FreeTournamentEntryPairsState(options, userId, pairs, this)
                : new AddTournamentEntryPairSideState(new AddTournamentEntryOpponentState(pairs, this));
    }
}
