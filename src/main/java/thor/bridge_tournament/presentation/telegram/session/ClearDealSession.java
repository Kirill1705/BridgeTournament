package thor.bridge_tournament.presentation.telegram.session;

import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.input.BoardDealService;
import thor.bridge_tournament.core.port.input.BoardDealService.DealClear;
import thor.bridge_tournament.presentation.telegram.BoardLookupMode;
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
    private CommandMenuSession warning;
    private boolean finished;

    public ClearDealSession(BoardDealService service, UUID userId, Update update, BoardLookupMode mode) {
        this.service = service;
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
            DealClear target = service.prepareDealClear(userId, selection.value(), selection.byId());
            if (target.linkedTournamentIds().size() > 1) {
                CommandMenuSession confirmation = new CommandMenuSession(update, List.of(
                        new CommandMenuSession.Choice("clear", "Очистить расклад", activeClient -> {
                            clear(target, selection, activeClient);
                            return Optional.empty();
                        })));
                confirmation.send(client, "Сдача №" + target.boardNumber()
                        + " используется в нескольких турнирах. Расклад и минимакс будут удалены во всех этих турнирах. Очистить?", true);
                warning = confirmation;
                return false;
            }
            clear(target, selection, client);
            finished = true;
            return true;
        } catch (TelegramApiException error) {
            throw new RuntimeException(error);
        }
    }

    private void clear(DealClear target, BoardSelectionInput.Selection selection, TelegramClient client) throws TelegramApiException {
        service.clearDeal(userId, target);
        TournamentMessages.send(client, chatId, "Расклад и минимакс " + selection.label() + " очищены.");
    }

}
