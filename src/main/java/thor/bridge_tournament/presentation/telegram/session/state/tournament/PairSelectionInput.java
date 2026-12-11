package thor.bridge_tournament.presentation.telegram.session.state.tournament;

import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;

import java.util.Comparator;
import java.util.List;

/** Search is deliberately restricted to the pairs allowed by the core for this board. */
public class PairSelectionInput {
    private SelectionButtons<PairDto> buttons = createButtons();
    private List<PairDto> matches;

    public void sendInfo(TelegramClient client, long chatId, String prompt, List<PairDto> pairs) throws TelegramApiException {
        buttons.sendInfo(client, chatId, prompt + "\nМожно ввести @username или фамилию любого игрока пары."
                + (matches == null ? "" : "\nРезультаты поиска; можно ввести другой запрос."), visible(pairs));
    }

    public SelectionButtons.Selection<PairDto> handle(Update update, TelegramClient client, List<PairDto> pairs) throws TelegramApiException {
        if (update.hasCallbackQuery()) {
            return buttons.handle(update, client, visible(pairs));
        }
        if (update.hasMessage() && update.getMessage().hasText()) {
            String input = update.getMessage().getText().strip();
            boolean username = input.startsWith("@");
            String value = username ? input.replaceFirst("^@+", "") : input;
            matches = value.isBlank() ? List.of() : pairs.stream()
                    .filter(pair -> matches(pair.firstPlayer(), value, username) || matches(pair.secondPlayer(), value, username)).toList();
            buttons = createButtons();
            if (matches.isEmpty()) {
                TournamentMessages.send(client, TelegramUtils.getChatId(update), "Среди доступных пар такого игрока нет. Проверьте ввод или выберите пару кнопкой.");
                matches = null;
            } else if (username && matches.size() == 1) {
                return new SelectionButtons.Selection<>(matches.getFirst(), false);
            }
        }
        return new SelectionButtons.Selection<>(null, false);
    }

    private boolean matches(UserDto user, String value, boolean username) {
        String actual = username ? user.username() : user.surname();
        return actual != null && (username ? actual.replaceFirst("^@+", "") : actual).equalsIgnoreCase(value);
    }

    private List<PairDto> visible(List<PairDto> pairs) {
        return (matches == null ? pairs : matches).stream()
                .sorted(Comparator.comparing(PairSelectionInput::label, String.CASE_INSENSITIVE_ORDER)).toList();
    }

    private SelectionButtons<PairDto> createButtons() {
        return new SelectionButtons<>(PairDto::id, PairSelectionInput::label, "pair");
    }

    public static String label(PairDto pair) {
        return shortName(pair.firstPlayer()) + " — " + shortName(pair.secondPlayer());
    }

    private static String shortName(UserDto user) {
        String name = user.name();
        String surname = user.surname();
        if (name == null || name.isBlank() || surname == null || surname.isBlank()) {
            return TournamentMessages.user(user);
        }
        return surname + " " + name.substring(0, name.offsetByCodePoints(0, 1)) + ".";
    }
}
