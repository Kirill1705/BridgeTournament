package thor.bridge_tournament.presentation.telegram.session.state.tournament;

import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class UserSelectionButtons {
    private static final int PAGE_SIZE = 8;
    private final String token = UUID.randomUUID().toString().substring(0, 8) + ":";
    private int page;

    public record Selection(UserDto user, boolean cancelled) {}
    private static final Selection NONE = new Selection(null, false);

    public void sendInfo(TelegramClient client, long chatId, String prompt, List<UserDto> users) throws TelegramApiException {
        int pages = Math.max(1, (users.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        page = Math.min(page, pages - 1);
        var rows = new ArrayList<InlineKeyboardRow>();
        for (int i = page * PAGE_SIZE; i < Math.min((page + 1) * PAGE_SIZE, users.size()); i++) {
            var user = users.get(i);
            rows.add(new InlineKeyboardRow(InlineKeyboardButton.builder()
                    .text((i + 1) + ". " + TournamentMessages.shorten(TournamentMessages.user(user), 60))
                    .callbackData(token + "user:" + user.id()).build()));
        }
        var navigation = new InlineKeyboardRow();
        if (page > 0) {
            navigation.add(InlineKeyboardButton.builder().text("← Назад").callbackData(token + "page:" + (page - 1)).build());
        }
        if (page + 1 < pages) {
            navigation.add(InlineKeyboardButton.builder().text("Далее →").callbackData(token + "page:" + (page + 1)).build());
        }
        if (!navigation.isEmpty()) {
            rows.add(navigation);
        }
        rows.add(new InlineKeyboardRow(InlineKeyboardButton.builder().text("Отмена").callbackData(token + "cancel").build()));
        String footer = users.isEmpty() ? "\nНет доступных игроков для выбора."
                : "\nСтраница " + (page + 1) + " из " + pages;
        client.execute(SendMessage.builder().chatId(chatId).text(prompt + footer + "\nОтмена: /cancel.")
                .replyMarkup(InlineKeyboardMarkup.builder().keyboard(rows).build()).build());
    }

    public Selection handle(Update update, TelegramClient client, List<UserDto> users) throws TelegramApiException {
        if (!update.hasCallbackQuery()) {
            return NONE;
        }
        var callback = update.getCallbackQuery();
        client.execute(AnswerCallbackQuery.builder().callbackQueryId(callback.getId()).build());
        String value = callback.getData();
        if (value == null || !value.startsWith(token)) {
            return NONE;
        }
        String action = value.substring(token.length());
        if (action.equals("cancel")) {
            return new Selection(null, true);
        }
        try {
            if (action.startsWith("page:")) {
                int requestedPage = Integer.parseInt(action.substring(5));
                if (requestedPage >= 0 && requestedPage < (users.size() + PAGE_SIZE - 1) / PAGE_SIZE) {
                    page = requestedPage;
                }
            } else if (action.startsWith("user:")) {
                UUID selectedId = UUID.fromString(action.substring(5));
                int start = Math.min(page * PAGE_SIZE, users.size());
                return users.subList(start, Math.min(start + PAGE_SIZE, users.size())).stream()
                        .filter(user -> user.id().equals(selectedId)).findFirst()
                        .map(user -> new Selection(user, false)).orElse(NONE);
            }
        } catch (IllegalArgumentException ignored) {
            // Malformed or outdated button data does not change the selection.
        }
        return NONE;
    }
}
