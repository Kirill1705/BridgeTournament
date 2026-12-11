package thor.bridge_tournament.presentation.telegram.session;

import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.dto.tournament.TournamentChoiceDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentProtocolDto;
import thor.bridge_tournament.core.port.input.BoardProtocolService;
import thor.bridge_tournament.presentation.telegram.BoardLookupMode;
import thor.bridge_tournament.presentation.telegram.BoardResultMessages;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public class ViewBoardSession implements UserSession {
    private final BoardProtocolService protocols;
    private final BoardResultMessages messages;
    private final UUID userId;
    private final long telegramUserId;
    private final long chatId;
    private final BoardSelectionInput boardInput;
    private TournamentChoiceInput tournamentInput;
    private int boardId;
    private boolean finished;

    public ViewBoardSession(BoardProtocolService protocols, BoardResultMessages messages, UUID userId, Update update,
                            BoardLookupMode mode) {
        this.protocols = protocols;
        this.messages = messages;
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
        try {
            if (tournamentInput != null) {
                Optional<TournamentChoiceDto> choice = tournamentInput.handle(update, client);
                if (choice.isEmpty()) return false;
                return sendProtocol(client, protocols.getById(userId, boardId, choice.get().id()));
            }
            Optional<BoardSelectionInput.Selection> input = boardInput.handle(update, client);
            if (input.isEmpty()) return false;
            BoardSelectionInput.Selection selected = input.get();
            if (!selected.byId()) return sendProtocol(client, protocols.getByNumberWithDirectorFallback(userId, selected.value()));
            boardId = selected.value();
            List<TournamentChoiceDto> choices = protocols.getTournamentChoices(userId, boardId);
            if (choices.isEmpty()) return sendProtocol(client, protocols.getById(userId, boardId));
            tournamentInput = new TournamentChoiceInput(choices, update);
            tournamentInput.sendPrompt(client);
            return false;
        } catch (TelegramApiException error) {
            throw new RuntimeException(error);
        }
    }

    private boolean sendProtocol(TelegramClient client, TournamentProtocolDto protocol) throws TelegramApiException {
        messages.sendProtocol(client, chatId, protocol);
        finished = true;
        return true;
    }
}
