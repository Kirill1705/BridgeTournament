package thor.bridge_tournament.presentation.telegram.session.state.entry;

import lombok.RequiredArgsConstructor;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.input.MovementService;
import thor.bridge_tournament.core.port.dto.movement.PairMovementEntryDto;
import thor.bridge_tournament.core.port.dto.movement.PairMovementNextRoundInfo;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;
import thor.bridge_tournament.presentation.telegram.session.SessionWithState;
import thor.bridge_tournament.presentation.telegram.session.state.tournament.SelectionButtons;
import thor.bridge_tournament.presentation.telegram.session.state.entry.data.AddEntryData;

import java.util.UUID;
import java.util.stream.Collectors;

@RequiredArgsConstructor
public class AddTournamentEntryBoardNumberState extends AddEntryBoardIdState {
    private final MovementService movements;
    private final UUID userId;
    private final SelectionButtons<Integer> boardButtons = new SelectionButtons<>(number -> number, number -> "Сдача " + number, "board");

    @Override
    public void sendInfo(TelegramClient client, long chatId, AddEntryData data) throws TelegramApiException {
        PairMovementNextRoundInfo next = movements.getMovementNextRound(userId);
        PairMovementEntryDto meeting = next.movementEntry();
        if (meeting == null) {
            TournamentMessages.movementNextRound(client, chatId, next);
            boardButtons.sendInfo(client, chatId, "Выберите снятую сдачу для доигрывания или введите её номер.", next.dealsNotPlayed().stream().sorted().toList());
            return;
        }
        if (!next.additionalMeetings().isEmpty()) {
            TournamentMessages.movementNextRound(client, chatId, next);
            boardButtons.sendInfo(client, chatId, "Выберите сдачу кнопкой или введите её номер.", next.dealsNotPlayed());
            return;
        }
        String opponents = meeting.opponents() == null ? "нет"
                : TournamentMessages.user(meeting.opponents().firstPlayer()) + " — " + TournamentMessages.user(meeting.opponents().secondPlayer());
        String boards = next.dealsNotPlayed().stream().sorted().map(String::valueOf).collect(Collectors.joining(", "));
        boardButtons.sendInfo(client, chatId, TournamentMessages.movementTableLabel(meeting)
                + ".\nСоперники: " + opponents + ".\nДоступные сдачи: " + boards
                + ".\nВыберите сдачу кнопкой или введите её номер.", next.dealsNotPlayed().stream().sorted().toList());
    }

    @Override
    public boolean handle(Update update, TelegramClient client, SessionWithState<AddEntryData> session) throws TelegramApiException {
        if (update.hasCallbackQuery()) {
            PairMovementNextRoundInfo next = movements.getMovementNextRound(userId);
            SelectionButtons.Selection<Integer> selection = boardButtons.handle(update, client, next.dealsNotPlayed().stream().sorted().toList());
            if (selection.cancelled()) {
                session.getData().setCancelled(true);
                return true;
            }
            if (selection.value() != null) {
                session.getData().clearEntry();
                session.getData().setBoardNumber(selection.value());
                session.getData().setMessageId(0);
                session.updateState(nextState(session.getData()));
            }
            return false;
        }
        return super.handle(update, client, session);
    }

    @Override
    protected boolean validateBoard(int number, TelegramClient client, long chatId) throws TelegramApiException {
        if (!movements.getMovementNextRound(userId).dealsNotPlayed().contains(number)) {
            TournamentMessages.send(client, chatId, "Этой сдачи нет среди доступных незаписанных сдач. Выберите номер из списка.");
            return false;
        }
        return true;
    }
}
