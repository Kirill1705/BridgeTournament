package thor.bridge_tournament.presentation.telegram.session;

import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.dto.board.BoardHandContextDto;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;

import java.util.Optional;

public class BoardSelectionInput {
    private static final String CANCEL_HINT = " Отмена: /cancel.";
    private final BoardHandContextDto context;
    private final long chatId;
    private final boolean byId;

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
        TournamentMessages.send(client, chatId, warning + "Введите номер сдачи." + CANCEL_HINT);
    }

    public Optional<Selection> handle(Update update, TelegramClient client) throws TelegramApiException {
        if (update.hasCallbackQuery()) {
            client.execute(AnswerCallbackQuery.builder().callbackQueryId(update.getCallbackQuery().getId()).build());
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
