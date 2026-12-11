package thor.bridge_tournament.presentation.telegram.session;

import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.dto.tournament.TournamentChoiceDto;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Objects;
import java.util.UUID;

public class TournamentChoiceInput {
    private final long telegramUserId;
    private final long chatId;
    private final Map<String, TournamentChoiceDto> buttons = new LinkedHashMap<>();

    public TournamentChoiceInput(List<TournamentChoiceDto> choices, Update update) {
        this.telegramUserId = TelegramUtils.getUser(update).getId();
        this.chatId = TelegramUtils.getChatId(update);
        String prefix = "tournament:" + UUID.randomUUID() + ":";
        for (TournamentChoiceDto choice : choices) buttons.put(prefix + buttons.size(), choice);
    }

    public void sendPrompt(TelegramClient client) throws TelegramApiException {
        List<InlineKeyboardRow> rows = buttons.entrySet().stream().map(entry -> {
            return new InlineKeyboardRow(InlineKeyboardButton.builder()
                    .text(TournamentMessages.shorten(label(entry.getValue()), TournamentMessages.MENU_BUTTON_LENGTH)).callbackData(entry.getKey()).build());
        }).toList();
        String names = buttons.values().stream().map(choice -> TournamentMessages.shorten(label(choice), 200))
                .collect(java.util.stream.Collectors.joining("\n"));
        client.execute(SendMessage.builder().chatId(chatId).text("Выберите турнир. Отмена: /cancel.\n" + names)
                .replyMarkup(InlineKeyboardMarkup.builder().keyboard(rows).build()).build());
    }

    private String label(TournamentChoiceDto choice) {
        return (choice.director() ? "Судья" : "Игрок") + " — " + Objects.toString(choice.name(), "Без названия");
    }

    public Optional<TournamentChoiceDto> handle(Update update, TelegramClient client) throws TelegramApiException {
        if (!update.hasCallbackQuery() || TelegramUtils.getUser(update).getId() != telegramUserId
                || TelegramUtils.getChatId(update) != chatId) return Optional.empty();
        TournamentChoiceDto choice = buttons.get(update.getCallbackQuery().getData());
        if (choice == null) return Optional.empty();
        client.execute(AnswerCallbackQuery.builder().callbackQueryId(update.getCallbackQuery().getId()).build());
        return Optional.of(choice);
    }

    public static Optional<UserSession> open(List<TournamentChoiceDto> choices, Update update, TelegramClient client,
                                             NextSession next) throws TelegramApiException {
        if (choices.isEmpty()) return Optional.of(next.open(Optional.empty(), client));
        TournamentChoiceInput input = new TournamentChoiceInput(choices, update);
        input.sendPrompt(client);
        return Optional.of(new SelectionSession(input, next));
    }

    @FunctionalInterface
    public interface NextSession {
        UserSession open(Optional<TournamentChoiceDto> choice, TelegramClient client) throws TelegramApiException;
    }

    private static class SelectionSession implements UserSession {
        private final TournamentChoiceInput input;
        private final NextSession next;
        private volatile UserSession delegate;
        private boolean cancelled;

        private SelectionSession(TournamentChoiceInput input, NextSession next) {
            this.input = input;
            this.next = next;
        }

        @Override
        public boolean handleMessage(Update update, TelegramClient client) {
            UserSession active = delegate;
            return active == null ? select(update, client) : active.handleMessage(update, client);
        }

        private synchronized boolean select(Update update, TelegramClient client) {
            if (delegate != null || cancelled) return false;
            try {
                Optional<TournamentChoiceDto> choice = input.handle(update, client);
                if (choice.isPresent()) delegate = next.open(choice, client);
                return false;
            } catch (TelegramApiException error) {
                throw new RuntimeException(error);
            }
        }

        @Override
        public boolean useBackgroundWorker(Update update) {
            UserSession active = delegate;
            return active != null && active.useBackgroundWorker(update);
        }

        @Override
        public synchronized void cancel() {
            cancelled = true;
            if (delegate != null) delegate.cancel();
        }
    }
}
