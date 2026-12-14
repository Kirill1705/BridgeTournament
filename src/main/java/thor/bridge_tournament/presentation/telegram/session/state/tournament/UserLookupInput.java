package thor.bridge_tournament.presentation.telegram.session.state.tournament;

import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.input.UserService;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;

import java.util.List;
import java.util.UUID;
import java.util.function.BiFunction;

public class UserLookupInput {
    public static final String INPUT_HINT = "Введите @username для поиска по username или фамилию без @.";
    private static final UserSelectionButtons.Selection NONE = new UserSelectionButtons.Selection(null, false);
    private List<UserDto> matches = List.of();
    private UserSelectionButtons buttons = new UserSelectionButtons();

    public boolean hasMatches() {
        return !matches.isEmpty();
    }

    public void sendInfo(TelegramClient client, long chatId, String prompt) throws TelegramApiException {
        if (matches.isEmpty()) {
            TournamentMessages.send(client, chatId, prompt + "\n" + INPUT_HINT + "\nОтмена: /cancel.");
        } else {
            buttons.sendInfo(client, chatId, prompt + "\nВыберите пользователя из результатов поиска.\n"
                    + INPUT_HINT + " Можно ввести другой запрос.", matches);
        }
    }

    public void sendRegistrationInfo(TelegramClient client, long chatId, String prompt, String callback) throws TelegramApiException {
        if (hasMatches()) {
            sendInfo(client, chatId, prompt);
            return;
        }
        InlineKeyboardButton register = InlineKeyboardButton.builder().text("Зарегистрировать").callbackData(callback).build();
        client.execute(SendMessage.builder().chatId(chatId)
                .text(prompt + "\n" + INPUT_HINT + "\nОтмена: /cancel.")
                .replyMarkup(InlineKeyboardMarkup.builder().keyboardRow(new InlineKeyboardRow(register)).build()).build());
    }

    public UserSelectionButtons.Selection handle(Update update, TelegramClient client, UserService users) throws TelegramApiException {
        return handle(update, client, (username, value) -> username
                ? users.findByUsername(IdentityProvider.TELEGRAM, value) : users.findBySurname(value), matches, false);
    }

    public UserSelectionButtons.Selection handle(Update update, TelegramClient client, UserService users,
                                                 UUID tournamentId) throws TelegramApiException {
        if (tournamentId == null) {
            return handle(update, client, users);
        }
        return handle(update, client, (username, value) -> username
                ? users.findByUsername(IdentityProvider.TELEGRAM, value, tournamentId)
                : users.findBySurname(value, tournamentId), matches, false);
    }

    public void sendInfo(TelegramClient client, long chatId, String prompt, List<UserDto> candidates) throws TelegramApiException {
        buttons.sendInfo(client, chatId, prompt + "\n" + INPUT_HINT, visible(candidates));
    }

    public UserSelectionButtons.Selection handle(Update update, TelegramClient client, List<UserDto> candidates) throws TelegramApiException {
        return handle(update, client, (username, value) -> candidates.stream().filter(user -> {
            String actual = username ? user.username() : user.surname();
            return actual != null && (username ? actual.replaceFirst("^@+", "") : actual).equalsIgnoreCase(value);
        }).toList(), visible(candidates), true);
    }

    private List<UserDto> visible(List<UserDto> candidates) {
        return matches.isEmpty() ? candidates : matches.stream().filter(candidates::contains).toList();
    }

    private UserSelectionButtons.Selection handle(Update update, TelegramClient client,
            BiFunction<Boolean, String, List<UserDto>> search, List<UserDto> candidates, boolean restricted) throws TelegramApiException {
        if (update.hasCallbackQuery()) {
            return buttons.handle(update, client, candidates);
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
        matches = TournamentMessages.sortedUsers(search.apply(byUsername, value));
        if (matches.isEmpty()) {
            TournamentMessages.send(client, TelegramUtils.getChatId(update), restricted
                    ? "Среди участников вашего турнира такого игрока нет. Проверьте ввод или выберите игрока кнопкой."
                    : byUsername
                    ? "Пользователь с таким username не найден. Проверьте написание и попросите его обратиться к боту."
                    : "Игроки с такой фамилией не найдены. Проверьте фамилию и попросите игрока заполнить профиль через /profile.");
        } else if (byUsername && matches.size() == 1) {
            UserDto selected = matches.getFirst();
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
