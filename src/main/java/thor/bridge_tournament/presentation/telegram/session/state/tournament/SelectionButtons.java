package thor.bridge_tournament.presentation.telegram.session.state.tournament;

import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

public class SelectionButtons<T> {
    private static final int PAGE_SIZE = 8;
    private static final int MAX_DETAIL_LENGTH = 300;

    private final Function<T, ?> id;
    private final Function<T, String> label;
    private final Function<T, String> details;
    private final String kind;

    public SelectionButtons(Function<T, ?> id, Function<T, String> label, String kind) {
        this(id, label, label, kind);
    }

    public SelectionButtons(Function<T, ?> id, Function<T, String> label, Function<T, String> details, String kind) {
        this.id = id;
        this.label = label;
        this.details = details;
        this.kind = kind;
    }
    private final String token = UUID.randomUUID().toString().substring(0, 8) + ":";
    private int page;

    public record Selection<T>(T value, boolean cancelled) {}

    public boolean handles(Update update) {
        return update.hasCallbackQuery() && update.getCallbackQuery().getData() != null
                && update.getCallbackQuery().getData().startsWith(token);
    }

    public void sendInfo(TelegramClient client, long chatId, String prompt, List<T> users) throws TelegramApiException {
        sendInfo(client, chatId, prompt, users, false);
    }

    public void sendInfo(TelegramClient client, long chatId, String prompt, List<T> users, boolean includeCancel)
            throws TelegramApiException {
        int pages = Math.max(1, (users.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        page = Math.min(page, pages - 1);
        List<InlineKeyboardRow> rows = new ArrayList<>();
        List<String> fullLabels = new ArrayList<>();
        for (int i = page * PAGE_SIZE; i < Math.min((page + 1) * PAGE_SIZE, users.size()); i++) {
            T user = users.get(i);
            String prefix = (i + 1) + ". ";
            String button = TournamentMessages.shorten(prefix + label.apply(user), TournamentMessages.MENU_BUTTON_LENGTH);
            String full = prefix + details.apply(user);
            if (!full.equals(button)) fullLabels.add(TournamentMessages.shorten(full, MAX_DETAIL_LENGTH));
            rows.add(new InlineKeyboardRow(InlineKeyboardButton.builder().text(button)
                    .callbackData(token + kind + ":" + id.apply(user)).build()));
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
        if (includeCancel && !users.isEmpty()) {
            rows.add(new InlineKeyboardRow(InlineKeyboardButton.builder().text("Отмена").callbackData(token + "cancel").build()));
        }
        String footer = users.isEmpty() ? "\nНет доступных игроков для выбора."
                : "\nСтраница " + (page + 1) + " из " + pages;
        String captions = fullLabels.isEmpty() ? "" : "\n\n" + String.join("\n", fullLabels);
        SendMessage message = SendMessage.builder().chatId(chatId).text(prompt + captions + footer + "\nОтмена: /cancel.").build();
        if (!rows.isEmpty()) message.setReplyMarkup(InlineKeyboardMarkup.builder().keyboard(rows).build());
        client.execute(message);
    }

    public Selection<T> handle(Update update, TelegramClient client, List<T> users) throws TelegramApiException {
        if (!update.hasCallbackQuery()) {
            return new Selection<>(null, false);
        }
        CallbackQuery callback = update.getCallbackQuery();
        client.execute(AnswerCallbackQuery.builder().callbackQueryId(callback.getId()).build());
        String value = callback.getData();
        if (value == null || !value.startsWith(token)) {
            return new Selection<>(null, false);
        }
        String action = value.substring(token.length());
        if (action.equals("cancel")) {
            return new Selection<>(null, true);
        }
        try {
            if (action.startsWith("page:")) {
                int requestedPage = Integer.parseInt(action.substring(5));
                if (requestedPage >= 0 && requestedPage < (users.size() + PAGE_SIZE - 1) / PAGE_SIZE) {
                    page = requestedPage;
                }
            } else if (action.startsWith(kind + ":")) {
                String selectedId = action.substring(kind.length() + 1);
                int start = Math.min(page * PAGE_SIZE, users.size());
                return users.subList(start, Math.min(start + PAGE_SIZE, users.size())).stream()
                        .filter(user -> id.apply(user).toString().equals(selectedId)).findFirst()
                        .map(user -> new Selection<>(user, false)).orElseGet(() -> new Selection<>(null, false));
            }
        } catch (IllegalArgumentException ignored) {
            // Malformed or outdated button data does not change the selection.
        }
        return new Selection<>(null, false);
    }
}
