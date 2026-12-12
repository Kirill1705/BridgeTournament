package thor.bridge_tournament.presentation.telegram.session;

import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentProtocolDto;
import thor.bridge_tournament.presentation.telegram.BoardLookupMode;
import thor.bridge_tournament.presentation.telegram.BoardResultMessages;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;

import java.util.Optional;
import java.util.function.IntFunction;

public class ViewBoardSession implements UserSession {
    private final BoardResultMessages messages;
    private final IntFunction<TournamentProtocolDto> lookup;
    private final long telegramUserId;
    private final long chatId;
    private final BoardSelectionInput boardInput;
    private boolean finished;

    public ViewBoardSession(BoardResultMessages messages, Update update, BoardLookupMode mode,
                            IntFunction<TournamentProtocolDto> lookup) {
        this.messages = messages;
        this.lookup = lookup;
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
            Optional<BoardSelectionInput.Selection> input = boardInput.handle(update, client);
            if (input.isEmpty()) return false;
            messages.sendProtocol(client, chatId, lookup.apply(input.get().value()));
            finished = true;
            return true;
        } catch (TelegramApiException error) {
            throw new RuntimeException(error);
        }
    }
}
