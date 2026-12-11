package thor.bridge_tournament.presentation.telegram.session;

import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.dto.board.BoardHandContextDto;
import thor.bridge_tournament.core.port.dto.board.BoardHandResultDto;
import thor.bridge_tournament.core.port.input.BoardDealService;
import thor.bridge_tournament.presentation.telegram.BoardLookupMode;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;

import java.util.Optional;
import java.util.UUID;

public class RestoreHandSession implements UserSession {
    private final BoardDealService service;
    private final UUID userId;
    private final UUID tournamentId;
    private final long telegramUserId;
    private final long chatId;
    private final BoardSelectionInput boardInput;
    private boolean finished;

    public RestoreHandSession(BoardDealService service, UUID userId, BoardHandContextDto context, Update update,
                            BoardLookupMode mode) {
        this.service = service;
        this.userId = userId;
        this.tournamentId = context.tournamentId();
        this.telegramUserId = TelegramUtils.getUser(update).getId();
        this.chatId = TelegramUtils.getChatId(update);
        this.boardInput = new BoardSelectionInput(context, chatId, mode);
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
            BoardSelectionInput.Selection selection = input.get();
            BoardHandResultDto result = selection.byId() ? service.restoreHand(userId, selection.value())
                    : service.restoreHand(userId, tournamentId, selection.value());
            finished = true;
            TournamentMessages.send(client, chatId, "Рука " + result.restoredDirection() + " " + selection.label() + " восстановлена.");
            return true;
        } catch (TelegramApiException error) {
            throw new RuntimeException(error);
        }
    }
}
