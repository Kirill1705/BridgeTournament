package thor.bridge_tournament.presentation.telegram.session;

import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.movement.PairMovementEntryDto;
import thor.bridge_tournament.core.port.input.MovementService;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;
import thor.bridge_tournament.presentation.telegram.session.state.tournament.UserSelectionButtons;

import java.util.List;
import java.util.UUID;

public class GetMovementCardByTdSession implements UserSession {
    private final MovementService movements;
    private final TournamentService tournaments;
    private final UUID tdId;
    private final long telegramUserId;
    private final long chatId;
    private final UserSelectionButtons buttons = new UserSelectionButtons();
    private boolean completed;

    public GetMovementCardByTdSession(MovementService movements, TournamentService tournaments, UUID tdId, Update update) {
        this.movements = movements;
        this.tournaments = tournaments;
        this.tdId = tdId;
        this.telegramUserId = TelegramUtils.getUser(update).getId();
        this.chatId = TelegramUtils.getChatId(update);
    }

    private List<UserDto> candidates() {
        return TournamentMessages.allPlayers(tournaments.getAllPlayers(tdId));
    }

    public void sendInfo(TelegramClient client) throws TelegramApiException {
        sendInfo(client, candidates());
    }

    private void sendInfo(TelegramClient client, List<UserDto> candidates) throws TelegramApiException {
        buttons.sendInfo(client, chatId, "Выберите участника вашего турнира, чтобы получить карточку движения его пары.", candidates);
    }

    @Override
    public boolean handleMessage(Update update, TelegramClient client) {
        if (TelegramUtils.getUser(update).getId() != telegramUserId || TelegramUtils.getChatId(update) != chatId) {
            return false;
        }
        if (completed) {
            return true;
        }
        try {
            List<UserDto> candidates = candidates();
            UserSelectionButtons.Selection selection = buttons.handle(update, client, candidates);
            if (selection.cancelled()) {
                TournamentMessages.send(client, chatId, "Действие отменено.");
                completed = true;
                return true;
            }
            if (selection.user() != null) {
                UserDto player = selection.user();
                List<PairMovementEntryDto> card = movements.getMovementCardByTd(tdId, player.id());
                TournamentMessages.movementCardByTd(client, chatId, player, card);
                completed = true;
                return true;
            }
            sendInfo(client, candidates);
            return false;
        } catch (TelegramApiException e) {
            throw new RuntimeException(e);
        }
    }
}
