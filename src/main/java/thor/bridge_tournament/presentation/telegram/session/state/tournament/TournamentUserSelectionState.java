package thor.bridge_tournament.presentation.telegram.session.state.tournament;

import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;
import thor.bridge_tournament.presentation.telegram.session.SessionWithState;
import thor.bridge_tournament.presentation.telegram.session.state.SessionState;

import java.util.List;

public class TournamentUserSelectionState implements SessionState<TournamentUserSelectionData> {
    private final UserSelectionButtons buttons = new UserSelectionButtons();
    private List<UserDto> candidatesForReply;

    @Override
    public void sendInfo(TelegramClient client, long chatId, TournamentUserSelectionData data) throws TelegramApiException {
        List<UserDto> candidates = candidatesForReply == null ? getCandidates(data) : candidatesForReply;
        // Reuse only within this update; the next update must load current participants.
        candidatesForReply = null;
        buttons.sendInfo(client, chatId, getPrompt(data), candidates, data.getAction() == TournamentUserSelectionData.Action.REMOVE_PLAYER);
    }

    protected String getPrompt(TournamentUserSelectionData data) {
        return switch (data.getAction()) {
            case DIRECTOR -> "Выберите нового судью турнира.\nНет нужного пользователя? Попросите его заполнить профиль через /profile.";
            case PLAYER -> "Выберите игрока, которого нужно добавить без пары.";
            case PAIR, DIRECTOR_PAIR, CHANGE_PLAYER -> throw new IllegalStateException("This action uses username input");
            case REMOVE_PLAYER -> "Выберите участника вашего турнира. Игрок без пары будет удалён один; если он в паре, будут удалены оба игрока пары.";
        };
    }

    protected List<UserDto> getCandidates(TournamentUserSelectionData data) {
        return data.remaining();
    }

    protected boolean validateSelection(UserDto selected, TelegramClient client, long chatId,
                                         SessionWithState<TournamentUserSelectionData> session) throws TelegramApiException {
        return true;
    }

    protected TournamentUserSelectionState nextState() {
        return new TournamentUserSelectionState();
    }

    @Override
    public boolean handle(Update update, TelegramClient client, SessionWithState<TournamentUserSelectionData> session) throws TelegramApiException {
        TournamentUserSelectionData data = session.getData();
        if (data.isComplete()) {
            buttons.handle(update, client, List.of());
            return true;
        }
        List<UserDto> candidates = getCandidates(data);
        UserSelectionButtons.Selection selection = buttons.handle(update, client, candidates);
        if (selection.cancelled()) {
            data.setCancelled(true);
            return true;
        }
        if (selection.user() != null && validateSelection(selection.user(), client, TelegramUtils.getChatId(update), session)) {
            data.getSelected().add(selection.user());
            if (data.isComplete()) {
                return true;
            }
            session.updateState(nextState());
            return false;
        }
        candidatesForReply = candidates;
        return false;
    }
}
