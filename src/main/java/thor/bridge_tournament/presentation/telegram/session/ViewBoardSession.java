package thor.bridge_tournament.presentation.telegram.session;

import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.dto.tournament_result.BoardViewDto;
import thor.bridge_tournament.core.port.dto.tournament_result.BoardViewDto.UnplayedBoard;
import thor.bridge_tournament.core.port.input.BoardProtocolService;
import thor.bridge_tournament.presentation.telegram.BoardLookupMode;
import thor.bridge_tournament.presentation.telegram.BoardResultMessages;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public class ViewBoardSession implements UserSession {
    private final BoardResultMessages messages;
    private final BoardProtocolService protocols;
    private final UUID userId;
    private final long telegramUserId;
    private final long chatId;
    private final BoardSelectionInput boardInput;
    private CommandMenuSession warning;
    private boolean finished;

    public ViewBoardSession(BoardResultMessages messages, BoardProtocolService protocols, Update update, UUID userId, BoardLookupMode mode) {
        this.messages = messages;
        this.protocols = protocols;
        this.userId = userId;
        this.telegramUserId = TelegramUtils.getUser(update).getId();
        this.chatId = TelegramUtils.getChatId(update);
        this.boardInput = new BoardSelectionInput(null, chatId, mode);
    }

    public void sendBoardPrompt(TelegramClient client) throws TelegramApiException {
        boardInput.sendPrompt(client);
    }

    @Override
    public boolean handleMessage(Update update, TelegramClient client) {
        if (TelegramUtils.getUser(update).getId() != telegramUserId || TelegramUtils.getChatId(update) != chatId) return false;
        if (finished) return true;
        if (warning != null) {
            finished = warning.handleMessage(update, client);
            return finished;
        }
        try {
            Optional<BoardSelectionInput.Selection> input = boardInput.handle(update, client);
            if (input.isEmpty()) return false;
            BoardSelectionInput.Selection selection = input.get();
            BoardViewDto view = protocols.viewAsCurrentRole(userId, selection.value(), selection.byId(), null);
            if (view.warning() != null) {
                warnBeforeViewing(update, client, selection, view.warning());
                return false;
            }
            messages.sendProtocol(client, chatId, view.protocol());
            finished = true;
            return true;
        } catch (TelegramApiException error) {
            throw new RuntimeException(error);
        }
    }

    private void warnBeforeViewing(Update update, TelegramClient client, BoardSelectionInput.Selection selection,
                                   UnplayedBoard unplayed) throws TelegramApiException {
        CommandMenuSession confirmation = new CommandMenuSession(update, List.of(
                new CommandMenuSession.Choice("view", "Показать сдачу", activeClient -> {
                    BoardViewDto view = protocols.viewAsCurrentRole(userId, selection.value(), selection.byId(), unplayed);
                    messages.sendProtocol(activeClient, chatId, view.protocol());
                    return Optional.empty();
                })));
        confirmation.send(client, "Вы ещё не играли сдачу №" + unplayed.boardNumber()
                + " как игрок. Открыть протокол с раскладом?", true);
        warning = confirmation;
    }
}
