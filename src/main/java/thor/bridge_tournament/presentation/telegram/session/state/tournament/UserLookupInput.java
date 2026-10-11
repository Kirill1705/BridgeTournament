package thor.bridge_tournament.presentation.telegram.session.state.tournament;

import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.input.UserService;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;

import java.util.List;

public class UserLookupInput {
    private static final String INPUT_HINT = "Введите @username для поиска по username или фамилию без @.";
    private static final UserSelectionButtons.Selection NONE = new UserSelectionButtons.Selection(null, false);
    private List<UserDto> matches = List.of();
    private UserSelectionButtons buttons = new UserSelectionButtons();

    public void sendInfo(TelegramClient client, long chatId, String prompt) throws TelegramApiException {
        if (matches.isEmpty()) {
            TournamentMessages.send(client, chatId, prompt + "\n" + INPUT_HINT + "\nОтмена: /cancel.");
        } else {
            buttons.sendInfo(client, chatId, prompt + "\nВыберите пользователя из результатов поиска.\n"
                    + INPUT_HINT + " Можно ввести другой запрос.", matches);
        }
    }

    public UserSelectionButtons.Selection handle(Update update, TelegramClient client, UserService users) throws TelegramApiException {
        if (update.hasCallbackQuery()) {
            return buttons.handle(update, client, matches);
        }
        if (!update.hasMessage() || !update.getMessage().hasText()) {
            return NONE;
        }
        String input = update.getMessage().getText().strip();
        boolean byUsername = input.startsWith("@");
        String value = byUsername ? input.replaceFirst("^@+", "") : input;
        reset();
        if (value.isBlank()) {
            TournamentMessages.send(client, TelegramUtils.getChatId(update), INPUT_HINT);
            return NONE;
        }
        matches = TournamentMessages.sortedUsers(byUsername
                ? users.findByUsername(IdentityProvider.TELEGRAM, value) : users.findBySurname(value));
        if (matches.isEmpty()) {
            TournamentMessages.send(client, TelegramUtils.getChatId(update), byUsername
                    ? "Пользователь с таким username не найден. Проверьте написание и попросите его обратиться к боту."
                    : "Игроки с такой фамилией не найдены. Проверьте фамилию и попросите игрока заполнить профиль: /register.");
        } else if (byUsername && matches.size() == 1) {
            var selected = matches.getFirst();
            reset();
            return new UserSelectionButtons.Selection(selected, false);
        }
        return NONE;
    }

    public void reset() {
        matches = List.of();
        buttons = new UserSelectionButtons();
    }
}
