package thor.bridge_tournament.presentation.telegram.session;

import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.dto.board.BoardHandContextDto;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;

import java.util.Optional;
import java.util.List;
import java.util.UUID;

public class BoardSelectionInput {
    private static final String CANCEL_HINT = " Отмена: /cancel.";
    private final BoardHandContextDto context;
    private final long chatId;
    private final String idButton;
    private final String numberButton;
    private boolean byId;
    private boolean choosing;

    public BoardSelectionInput(BoardHandContextDto context, long chatId) {
        this(context, chatId, false);
    }

    public BoardSelectionInput(BoardHandContextDto context, long chatId, boolean offerId) {
        this.context = context;
        this.chatId = chatId;
        this.byId = context.tournamentId() == null;
        this.idButton = !byId && offerId ? "board-id:" + UUID.randomUUID() : null;
        this.numberButton = null;
    }

    public BoardSelectionInput(long chatId) {
        this.context = null;
        this.chatId = chatId;
        this.idButton = "board-id:" + UUID.randomUUID();
        this.numberButton = "board-number:" + UUID.randomUUID();
        this.choosing = true;
    }

    public void sendPrompt(TelegramClient client) throws TelegramApiException {
        if (choosing) {
            InlineKeyboardButton id = InlineKeyboardButton.builder().text("По внутреннему ID").callbackData(idButton).build();
            InlineKeyboardButton number = InlineKeyboardButton.builder().text("По номеру в турнире").callbackData(numberButton).build();
            client.execute(SendMessage.builder().chatId(chatId).text("Как найти сдачу?" + CANCEL_HINT)
                    .replyMarkup(InlineKeyboardMarkup.builder().keyboardRow(new InlineKeyboardRow(id, number)).build()).build());
            return;
        }
        if (byId) {
            TournamentMessages.send(client, chatId, "Введите внутренний ID сдачи." + CANCEL_HINT);
            return;
        }
        if (context == null) {
            TournamentMessages.send(client, chatId, "Введите номер сдачи в вашем текущем турнире." + CANCEL_HINT);
            return;
        }
        String warning = context.directorFallback()
                ? "У вас нет текущего турнира игрока. Используется ваш турнир судьи «" + context.tournamentName() + "».\n"
                : "Турнир «" + context.tournamentName() + "».\n";
        String prompt = warning + "Введите номер сдачи." + CANCEL_HINT;
        if (idButton == null) {
            TournamentMessages.send(client, chatId, prompt);
            return;
        }
        InlineKeyboardButton button = InlineKeyboardButton.builder().text("Ввести внутренний ID").callbackData(idButton).build();
        client.execute(SendMessage.builder().chatId(chatId).text(prompt)
                .replyMarkup(InlineKeyboardMarkup.builder().keyboard(List.of(new InlineKeyboardRow(button))).build()).build());
    }

    public Optional<Selection> handle(Update update, TelegramClient client) throws TelegramApiException {
        if (update.hasCallbackQuery()) {
            client.execute(AnswerCallbackQuery.builder().callbackQueryId(update.getCallbackQuery().getId()).build());
            String action = update.getCallbackQuery().getData();
            if (choosing && (idButton.equals(action) || numberButton.equals(action))) {
                choosing = false;
                byId = idButton.equals(action);
                sendPrompt(client);
            } else if (numberButton == null && !byId && idButton != null && idButton.equals(action)) {
                byId = true;
                sendPrompt(client);
            }
            return Optional.empty();
        }
        if (!update.hasMessage() || !update.getMessage().hasText()) return Optional.empty();
        if (choosing) {
            TournamentMessages.send(client, chatId, "Сначала выберите способ поиска кнопкой.");
            return Optional.empty();
        }
        try {
            int value = Integer.parseInt(update.getMessage().getText().strip());
            if (value <= 0) throw new NumberFormatException();
            return Optional.of(new Selection(value, byId));
        } catch (NumberFormatException error) {
            TournamentMessages.send(client, chatId, byId ? "Введите положительный целый внутренний ID сдачи."
                    : "Введите положительный целый номер сдачи.");
            return Optional.empty();
        }
    }

    public record Selection(int value, boolean byId) {
        public String label() {
            return byId ? "сдачи с ID " + value : "сдачи " + value;
        }
    }
}
