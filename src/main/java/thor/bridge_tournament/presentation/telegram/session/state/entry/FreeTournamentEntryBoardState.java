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
    private final Mode mode;
    private List<PairDto> pairs;

    @Override
    protected boolean validateBoard(int number, TelegramClient client, long chatId) throws TelegramApiException {
        pairs = switch (mode) {
            case DIRECTOR, DIRECTOR_CORRECTION -> options.getAvailablePairsByTd(userId, number, null);
            case PLAYER -> options.getAvailableOpponents(userId, number);
            case OUTSIDE_MOVEMENT -> options.getAvailableOpponentsOutsideMovement(userId, number);
        };
        if (director() ? pairs.size() < 2 : pairs.isEmpty()) {
            String message = switch (mode) {
                case DIRECTOR -> "В турнире должно быть хотя бы две пары для ввода результата.";
                case DIRECTOR_CORRECTION -> "На этой сдаче нет сохранённых результатов для исправления. Введите другой номер.";
                case OUTSIDE_MOVEMENT -> "Для этой сдачи нет свободной встречи вне расписания. Введите другой номер сдачи.";
                case PLAYER -> "Для этой сдачи нет доступных пар: результат уже введён или нет свободных соперников."
                        + " Для исправления последнего ввода откройте /boards и выберите «Исправить результат». Можно ввести другой номер сдачи.";
            };
            TournamentMessages.send(client, chatId, message);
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
        return director() ? new FreeTournamentEntryPairsState(options, userId, pairs, this, mode == Mode.DIRECTOR_CORRECTION)
                : new AddTournamentEntryPairSideState(new AddTournamentEntryOpponentState(pairs, this));
    }

    private boolean director() {
        return mode == Mode.DIRECTOR || mode == Mode.DIRECTOR_CORRECTION;
    }

    public enum Mode { PLAYER, OUTSIDE_MOVEMENT, DIRECTOR, DIRECTOR_CORRECTION }
}
