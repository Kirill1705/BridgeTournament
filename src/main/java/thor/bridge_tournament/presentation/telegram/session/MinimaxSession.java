package thor.bridge_tournament.presentation.telegram.session;

import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.dto.board.BoardHandContextDto;
import thor.bridge_tournament.core.port.input.BoardMinimaxService;
import thor.bridge_tournament.presentation.telegram.BoardLookupMode;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;

import java.util.Optional;
import java.util.UUID;

public class MinimaxSession implements UserSession {
    private final BoardMinimaxService service;
    private final UUID userId;
    private final BoardHandContextDto context;
    private final long telegramUserId;
    private final long chatId;
    private final BoardSelectionInput boardInput;
    private boolean finished;

    public MinimaxSession(BoardMinimaxService service, UUID userId, BoardHandContextDto context, Update update,
                            BoardLookupMode mode) {
        this.service = service;
        this.userId = userId;
        this.context = context;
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
            BoardSelectionInput.Selection selected = input.get();
            if (selected.byId()) service.calculate(userId, selected.value());
            else service.calculate(userId, context.tournamentId(), selected.value());
            finished = true;
            TournamentMessages.send(client, chatId, "Запрос на расчёт минимакса " + selected.label()
                    + " принят. Сообщение об успехе или ошибке придёт отдельно.");
            return true;
        } catch (TelegramApiException error) {
            throw new RuntimeException(error);
        }
    }
}
