package thor.bridge_tournament.presentation.telegram.session;

import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.dto.tournament.TournamentChoiceDto;
import thor.bridge_tournament.core.port.input.BoardDealService;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public class ClearDealSession implements UserSession {
    private final BoardDealService service;
    private final UUID userId;
    private final long telegramUserId;
    private final long chatId;
    private final BoardSelectionInput boardInput;
    private TournamentChoiceInput tournamentInput;
    private UUID tournamentId;
    private boolean finished;

    public ClearDealSession(BoardDealService service, UUID userId, Update update) {
        this.service = service;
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
            if (tournamentInput != null) {
                Optional<TournamentChoiceDto> choice = tournamentInput.handle(update, client);
                if (choice.isEmpty()) return false;
                TournamentChoiceDto selected = choice.get();
                TournamentMessages.send(client, chatId, "Турнир «" + selected.name() + "». Введите номер сдачи. Отмена: /cancel.");
                tournamentId = selected.id();
                tournamentInput = null;
                return false;
            }
            Optional<BoardSelectionInput.Selection> input = boardInput.handle(update, client, activeClient -> chooseTournament(update, activeClient));
            if (input.isEmpty()) return false;
            BoardSelectionInput.Selection selection = input.get();
            if (selection.byId()) service.clearDealById(userId, selection.value());
            else if (tournamentId != null) service.clearDealByNumber(userId, tournamentId, selection.value());
            else service.clearDealByNumber(userId, selection.value());
            finished = true;
            TournamentMessages.send(client, chatId, "Расклад и минимакс " + selection.label() + " очищены.");
            return true;
        } catch (TelegramApiException error) {
            throw new RuntimeException(error);
        }
    }

    private void chooseTournament(Update update, TelegramClient client) throws TelegramApiException {
        List<TournamentChoiceDto> choices = service.getTournamentChoices(userId);
        if (choices.isEmpty()) {
            boardInput.sendPrompt(client);
        } else {
            tournamentInput = new TournamentChoiceInput(choices, update);
            tournamentInput.sendPrompt(client);
        }
    }
}
