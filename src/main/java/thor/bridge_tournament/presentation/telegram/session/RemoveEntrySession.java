package thor.bridge_tournament.presentation.telegram.session;

import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.exception.BoardEntryStateException;
import thor.bridge_tournament.core.exception.BoardWithdrawalConfirmationRequiredException;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.input.MovementService;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;
import thor.bridge_tournament.presentation.telegram.session.state.tournament.PairSelectionInput;
import thor.bridge_tournament.presentation.telegram.session.state.tournament.SelectionButtons;

import java.util.List;
import java.util.UUID;

public class RemoveEntrySession implements UserSession {
    private final MovementService movements;
    private final UUID tdId;
    private final long telegramUserId;
    private final long chatId;
    private final PairSelectionInput pairs = new PairSelectionInput();
    private PairDto selectedPair;
    private Integer boardNumber;
    private BoardEntryDto confirmation;
    private boolean scheduled;
    private String confirmationToken;
    private boolean completed;

    public RemoveEntrySession(MovementService movements, UUID tdId, Update update) {
        this.movements = movements;
        this.tdId = tdId;
        this.telegramUserId = TelegramUtils.getUser(update).getId();
        this.chatId = TelegramUtils.getChatId(update);
    }

    public void sendPairs(TelegramClient client, List<PairDto> candidates) throws TelegramApiException {
        pairs.sendInfo(client, chatId, "Выберите пару.", candidates);
    }

    @Override
    public boolean handleMessage(Update update, TelegramClient client) {
        if (TelegramUtils.getUser(update).getId() != telegramUserId || TelegramUtils.getChatId(update) != chatId) return false;
        if (completed) return true;
        try {
            if (selectedPair == null) {
                List<PairDto> candidates = movements.getPairsForWithdrawal(tdId);
                SelectionButtons.Selection<PairDto> selection = pairs.handle(update, client, candidates);
                if (selection.cancelled()) return cancel(client);
                if (selection.value() == null) {
                    sendPairs(client, candidates);
                } else {
                    selectedPair = selection.value();
                    TournamentMessages.send(client, chatId, "Пара: " + PairSelectionInput.label(selectedPair)
                            + ".\nВведите номер сдачи. Отмена: /cancel.");
                }
                return false;
            }
            if (confirmation != null) {
                if (!update.hasCallbackQuery()) return false;
                CallbackQuery callback = update.getCallbackQuery();
                client.execute(AnswerCallbackQuery.builder().callbackQueryId(callback.getId()).build());
                if ((confirmationToken + "no").equals(callback.getData())) return cancel(client);
                if (!(confirmationToken + "yes").equals(callback.getData())) return false;
            } else {
                if (update.hasCallbackQuery()) {
                    client.execute(AnswerCallbackQuery.builder().callbackQueryId(update.getCallbackQuery().getId()).build());
                    return false;
                }
                if (!update.hasMessage() || !update.getMessage().hasText()) return false;
                try {
                    boardNumber = Integer.parseInt(update.getMessage().getText().strip());
                    if (boardNumber <= 0) throw new NumberFormatException();
                } catch (NumberFormatException e) {
                    TournamentMessages.send(client, chatId, "Введите положительный целый номер сдачи.");
                    return false;
                }
            }
            boolean deleted = movements.withdrawBoard(tdId, selectedPair.firstPlayer().id(), boardNumber, confirmation);
            completed = true;
            TournamentMessages.send(client, chatId, deleted
                    ? "Результат сдачи " + boardNumber + " удалён." + (scheduled
                            ? " Сдача убрана из расписания обеих пар и не будет предлагаться для доигрывания." : "")
                    : "Сдача " + boardNumber + " снята с основной очереди обеих пар. Её можно будет доиграть после остальных сдач по расписанию.");
            return true;
        } catch (BoardWithdrawalConfirmationRequiredException e) {
            BoardEntryDto entry = e.getEntry();
            if (!e.isScheduled() && !selectedPair.id().equals(entry.ns().id()) && !selectedPair.id().equals(entry.ew().id())) {
                throw new BoardEntryStateException(BoardEntryStateException.Reason.NO_RESULT_FOR_PAIR);
            }
            scheduled = e.isScheduled();
            try {
                sendConfirmation(client, entry);
                return false;
            } catch (TelegramApiException telegramException) {
                throw new RuntimeException(telegramException);
            }
        } catch (TelegramApiException e) {
            throw new RuntimeException(e);
        }
    }

    private void sendConfirmation(TelegramClient client, BoardEntryDto entry) throws TelegramApiException {
        boolean changed = confirmation != null;
        confirmation = entry;
        confirmationToken = UUID.randomUUID().toString().substring(0, 8) + ":withdraw:";
        InlineKeyboardMarkup keyboard = InlineKeyboardMarkup.builder().keyboardRow(new InlineKeyboardRow(
                InlineKeyboardButton.builder().text("Да").callbackData(confirmationToken + "yes").build(),
                InlineKeyboardButton.builder().text("Нет").callbackData(confirmationToken + "no").build())).build();
        client.execute(SendMessage.builder().chatId(chatId)
                .text((changed ? "Результат изменился. Проверьте его и подтвердите заново.\n" : "")
                        + "У сдачи " + boardNumber + " уже есть результат (" + entry.status() + ").\nNS: "
                        + PairSelectionInput.label(entry.ns()) + "\nEW: " + PairSelectionInput.label(entry.ew())
                        + "\nАвтор: " + TournamentMessages.user(entry.writer())
                        + (scheduled
                                ? "\n\nУдалить результат и убрать сдачу из расписания обеих пар? Для доигрывания она больше предлагаться не будет."
                                : "\n\nУдалить результат?"))
                .replyMarkup(keyboard).build());
    }

    private boolean cancel(TelegramClient client) throws TelegramApiException {
        completed = true;
        TournamentMessages.send(client, chatId, "Действие отменено.");
        return true;
    }
}
