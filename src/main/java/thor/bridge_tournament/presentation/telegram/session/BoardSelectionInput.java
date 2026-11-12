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

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public class BoardSelectionInput {
    private static final String CANCEL_HINT = " Отмена: /cancel.";
    private final BoardHandContextDto context;
    private final long chatId;
    private final String byIdToken = UUID.randomUUID() + ":board-id";
    private boolean byId;

    public BoardSelectionInput(BoardHandContextDto context, long chatId) {
        this.context = context;
        this.chatId = chatId;
        this.byId = context.tournamentId() == null;
    }

    public void sendPrompt(TelegramClient client) throws TelegramApiException {
        if (byId) {
            TournamentMessages.send(client, chatId, "Введите внутренний ID сдачи." + CANCEL_HINT);
            return;
        }
        String warning = context.directorFallback()
                ? "У вас нет текущего турнира игрока. Используется ваш турнир судьи «" + context.tournamentName() + "».\n"
                : "Турнир «" + context.tournamentName() + "».\n";
        client.execute(SendMessage.builder().chatId(chatId).text(warning + "Введите номер сдачи." + CANCEL_HINT)
                .replyMarkup(InlineKeyboardMarkup.builder().keyboard(List.of(new InlineKeyboardRow(
                        InlineKeyboardButton.builder().text("По внутреннему ID").callbackData(byIdToken).build()))).build()).build());
    }

    public Optional<Selection> handle(Update update, TelegramClient client) throws TelegramApiException {
        if (update.hasCallbackQuery()) {
            client.execute(AnswerCallbackQuery.builder().callbackQueryId(update.getCallbackQuery().getId()).build());
            if (!byId && byIdToken.equals(update.getCallbackQuery().getData())) {
                byId = true;
                sendPrompt(client);
            }
            return Optional.empty();
        }
        if (!update.hasMessage() || !update.getMessage().hasText()) return Optional.empty();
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
