package thor.bridge_tournament.presentation.telegram.session;

import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public class CommandMenuSession implements UserSession {
    private static final String CANCEL = "cancel";

    private final String token;
    private final long chatId;
    private final long telegramId;
    private final List<Choice> choices;
    private volatile UserSession delegate;

    public CommandMenuSession(Update opened, List<Choice> choices) {
        this(opened, choices, UUID.randomUUID().toString().substring(0, 8) + ":menu:");
    }

    public CommandMenuSession(Update opened, List<Choice> choices, String token) {
        this.chatId = TelegramUtils.getChatId(opened);
        this.telegramId = TelegramUtils.getUser(opened).getId();
        this.choices = choices;
        this.token = token;
    }

    public void send(TelegramClient client, String title, boolean includeCancel) throws TelegramApiException {
        List<InlineKeyboardRow> rows = new ArrayList<>();
        for (Choice choice : choices) {
            rows.add(row(choice.label(), choice.key()));
        }
        if (includeCancel) rows.add(row("Отмена", CANCEL));
        client.execute(SendMessage.builder().chatId(chatId).text(title)
                .replyMarkup(InlineKeyboardMarkup.builder().keyboard(rows).build()).build());
    }

    private InlineKeyboardRow row(String label, String action) {
        return new InlineKeyboardRow(InlineKeyboardButton.builder()
                .text(TournamentMessages.shorten(label, TournamentMessages.MENU_BUTTON_LENGTH)).callbackData(token + action).build());
    }

    @Override
    public boolean handleMessage(Update update, TelegramClient client) {
        if (TelegramUtils.getChatId(update) != chatId || TelegramUtils.getUser(update).getId() != telegramId) return false;
        if (delegate != null) return delegate.handleMessage(update, client);
        if (!update.hasCallbackQuery()) return false;
        CallbackQuery callback = update.getCallbackQuery();
        try {
            client.execute(AnswerCallbackQuery.builder().callbackQueryId(callback.getId()).build());
            String value = callback.getData();
            if (value == null || !value.startsWith(token)) return false;
            String selected = value.substring(token.length());
            if (selected.equals(CANCEL)) return true;
            Optional<Choice> choice = choices.stream().filter(candidate -> candidate.key().equals(selected)).findFirst();
            if (choice.isEmpty()) return false;
            delegate = choice.get().action().open(client).orElse(null);
            return delegate == null;
        } catch (TelegramApiException error) {
            throw new RuntimeException(error);
        }
    }

    @Override
    public boolean useBackgroundWorker(Update update) {
        return delegate != null && delegate.useBackgroundWorker(update);
    }

    @Override
    public void cancel() {
        if (delegate != null) delegate.cancel();
    }

    public record Choice(String key, String label, Action action) {
    }

    @FunctionalInterface
    public interface Action {
        public Optional<UserSession> open(TelegramClient client) throws TelegramApiException;
    }
}
