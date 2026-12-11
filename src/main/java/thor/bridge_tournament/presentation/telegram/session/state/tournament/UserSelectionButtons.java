package thor.bridge_tournament.presentation.telegram.session.state.tournament;

import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;

import java.util.List;

public class UserSelectionButtons {
    private final SelectionButtons<UserDto> buttons = new SelectionButtons<>(UserDto::id,
            TournamentMessages::user, "user");

    public record Selection(UserDto user, boolean cancelled) {}

    public void sendInfo(TelegramClient client, long chatId, String prompt, List<UserDto> users) throws TelegramApiException {
        buttons.sendInfo(client, chatId, prompt, users);
    }

    public void sendInfo(TelegramClient client, long chatId, String prompt, List<UserDto> users, boolean includeCancel)
            throws TelegramApiException {
        buttons.sendInfo(client, chatId, prompt, users, includeCancel);
    }

    public Selection handle(Update update, TelegramClient client, List<UserDto> users) throws TelegramApiException {
        SelectionButtons.Selection<UserDto> selected = buttons.handle(update, client, users);
        return new Selection(selected.value(), selected.cancelled());
    }
}
