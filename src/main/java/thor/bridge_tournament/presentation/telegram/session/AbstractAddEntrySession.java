package thor.bridge_tournament.presentation.telegram.session;

import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageText;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.dto.board.PairBoardResult;
import thor.bridge_tournament.core.port.dto.board.RawBoardEntry;
import thor.bridge_tournament.presentation.telegram.BoardResultMessages;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;
import thor.bridge_tournament.presentation.telegram.session.state.SessionState;
import thor.bridge_tournament.presentation.telegram.session.state.entry.data.AddEntryData;

import java.util.UUID;

public abstract class AbstractAddEntrySession extends AbstractSessionWithState<AddEntryData> {
    protected final UUID userId;
    private final long telegramUserId;
    private final long chatId;
    private PairBoardResult savedResult;

    protected AbstractAddEntrySession(Update update, TelegramClient client,
                                      UUID userId, SessionState<AddEntryData> state, AddEntryData data) {
        super(state, update, client, data);
        this.userId = userId;
        this.telegramUserId = TelegramUtils.getUser(update).getId();
        this.chatId = TelegramUtils.getChatId(update);
    }

    protected abstract PairBoardResult saveEntry(RawBoardEntry entry);

    @Override
    public boolean handleMessage(Update update, TelegramClient client) {
        if (TelegramUtils.getUser(update).getId() != telegramUserId || TelegramUtils.getChatId(update) != chatId) {
            return false;
        }
        if (savedResult != null) {
            try {
                if (update.hasCallbackQuery()) {
                    client.execute(AnswerCallbackQuery.builder().callbackQueryId(update.getCallbackQuery().getId()).build());
                }
                finishInteractiveChain(TelegramUtils.getChatId(update), client);
                return true;
            } catch (TelegramApiException e) {
                return false;
            }
        }
        return super.handleMessage(update, client);
    }

    @Override
    protected void finishInteractiveChain(long chatId, TelegramClient client) throws TelegramApiException {
        if (getData().isCancelled()) {
            TournamentMessages.send(client, chatId, "Действие отменено.");
            return;
        }
        if (savedResult == null) {
            AddEntryData data = getData();
            savedResult = saveEntry(new RawBoardEntry(data.getContractString(), data.getDeclarer(),
                    data.getLeadString(), data.getSign() != null ? data.getResultInt() : 0));
        }
        String details = BoardResultMessages.detailsWithScore(getData().toFormattedString(), savedResult.points());
        if (savedResult.warning() != null) details += "\n\nПредупреждение: " + savedResult.warning();
        client.execute(EditMessageText.builder().chatId(chatId).messageId(getData().getMessageId())
                .text(details)
                .replyMarkup(null).build());
    }
}
