package thor.bridge_tournament.presentation.telegram.session;

import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentProtocolDto;
import thor.bridge_tournament.core.port.input.BoardProtocolService;
import thor.bridge_tournament.presentation.telegram.BoardResultMessages;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;

import java.util.Optional;
import java.util.UUID;

public class ViewBoardSession implements UserSession {
    private final BoardProtocolService protocols;
    private final BoardResultMessages messages;
    private final UUID userId;
    private final long telegramUserId;
    private final long chatId;
    private final BoardSelectionInput boardInput;
    private boolean finished;

    public ViewBoardSession(BoardProtocolService protocols, BoardResultMessages messages, UUID userId, Update update) {
        this.protocols = protocols;
        this.messages = messages;
        this.userId = userId;
        this.telegramUserId = TelegramUtils.getUser(update).getId();
        this.chatId = TelegramUtils.getChatId(update);
        this.boardInput = new BoardSelectionInput(chatId);
    }

    public void sendBoardPrompt(TelegramClient client) throws TelegramApiException {
        boardInput.sendPrompt(client);
    }

    @Override
    public boolean handleMessage(Update update, TelegramClient client) {
        if (TelegramUtils.getUser(update).getId() != telegramUserId || TelegramUtils.getChatId(update) != chatId) return false;
        if (finished) return true;
        try {
            Optional<BoardSelectionInput.Selection> input = boardInput.handle(update, client);
            if (input.isEmpty()) return false;
            BoardSelectionInput.Selection selected = input.get();
            TournamentProtocolDto protocol = selected.byId() ? protocols.getById(userId, selected.value())
                    : protocols.getByNumber(userId, selected.value());
            messages.sendProtocol(client, chatId, protocol);
            finished = true;
            return true;
        } catch (TelegramApiException error) {
            throw new RuntimeException(error);
        }
    }
}
