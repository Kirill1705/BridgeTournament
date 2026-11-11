package thor.bridge_tournament.presentation.telegram.session;

import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.domain.board.Direction;
import thor.bridge_tournament.core.exception.HandOverwriteConfirmationRequiredException;
import thor.bridge_tournament.core.port.dto.board.BoardHandContextDto;
import thor.bridge_tournament.core.port.dto.board.BoardHandResultDto;
import thor.bridge_tournament.core.port.input.BoardDealService;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;

public class HandSession implements UserSession {
    private static final String CANCEL_HINT = " Отмена: /cancel.";
    private final BoardDealService service;
    private final UUID userId;
    private final BoardHandContextDto context;
    private final long telegramUserId;
    private final long chatId;
    private Step step = Step.BOARD;
    private int boardNumber;
    private Direction direction;
    private String previousHand;
    private String buttonToken = UUID.randomUUID() + ":";

    public HandSession(BoardDealService service, UUID userId, BoardHandContextDto context, Update update) {
        this.service = service;
        this.userId = userId;
        this.context = context;
        this.telegramUserId = TelegramUtils.getUser(update).getId();
        this.chatId = TelegramUtils.getChatId(update);
    }

    public void sendBoardPrompt(TelegramClient client) throws TelegramApiException {
        String warning = context.directorFallback()
                ? "У вас нет текущего турнира игрока. Будет изменён ваш турнир судьи «" + context.tournamentName() + "».\n"
                : "Турнир «" + context.tournamentName() + "».\n";
        TournamentMessages.send(client, chatId, warning + "Введите номер сдачи." + CANCEL_HINT);
    }

    @Override
    public boolean handleMessage(Update update, TelegramClient client) {
        if (TelegramUtils.getUser(update).getId() != telegramUserId || TelegramUtils.getChatId(update) != chatId) return false;
        if (step == Step.DONE) return true;
        try {
            if (update.hasCallbackQuery()) {
                client.execute(AnswerCallbackQuery.builder().callbackQueryId(update.getCallbackQuery().getId()).build());
                String data = update.getCallbackQuery().getData();
                if (data == null || !data.startsWith(buttonToken)) return false;
                String value = data.substring(buttonToken.length());
                if (step == Step.SIDE) {
                    direction = Arrays.stream(Direction.values()).filter(side -> side.name().equals(value)).findFirst().orElse(null);
                    if (direction == null) return false;
                    previousHand = service.getHandForEntry(userId, context.tournamentId(), boardNumber, direction);
                    if (previousHand == null) sendHandPrompt(client);
                    else sendConfirmation(client);
                } else if (step == Step.CONFIRM) {
                    if (value.equals("no")) {
                        step = Step.DONE;
                        TournamentMessages.send(client, chatId, "Перезапись отменена.");
                        return true;
                    }
                    if (value.equals("yes")) sendHandPrompt(client);
                }
                return false;
            }
            if (!update.hasMessage() || !update.getMessage().hasText()) return false;
            String text = update.getMessage().getText().strip();
            if (step == Step.BOARD) {
                try {
                    boardNumber = Integer.parseInt(text);
                    if (boardNumber <= 0) throw new NumberFormatException();
                } catch (NumberFormatException error) {
                    TournamentMessages.send(client, chatId, "Введите положительный целый номер сдачи.");
                    return false;
                }
                step = Step.SIDE;
                var buttons = new InlineKeyboardRow();
                for (Direction side : Direction.values()) buttons.add(button(side.name(), side.name()));
                sendButtons(client, "Сдача " + boardNumber + ". Выберите сторону руки." + CANCEL_HINT, buttons);
            } else if (step == Step.HAND) {
                return save(client, text);
            }
            return false;
        } catch (TelegramApiException error) {
            throw new RuntimeException(error);
        }
    }

    private void sendHandPrompt(TelegramClient client) throws TelegramApiException {
        step = Step.HAND;
        buttonToken = UUID.randomUUID() + ":";
        TournamentMessages.send(client, chatId, "Введите 13 карт руки " + direction
                + " в формате пика.черва.бубна.трефа. Десятка — T, ренонс — пустая часть между точками.\n"
                + "Примеры:\nAK54.QJT5.65.KJ2\nAT64..J9854.KQJ6 (ренонс в червах)." + CANCEL_HINT);
    }

    private void sendConfirmation(TelegramClient client) throws TelegramApiException {
        buttonToken = UUID.randomUUID() + ":";
        step = Step.CONFIRM;
        sendButtons(client, "Рука " + direction + " сдачи " + boardNumber + " уже заполнена.\nСейчас: "
                        + previousHand + "\nПерезаписать?" + CANCEL_HINT,
                new InlineKeyboardRow(button("Да", "yes"), button("Нет", "no")));
    }

    private boolean save(TelegramClient client, String hand) throws TelegramApiException {
        BoardHandResultDto result;
        try {
            result = service.setHand(userId, context.tournamentId(), boardNumber, direction, hand, previousHand);
        } catch (HandOverwriteConfirmationRequiredException error) {
            previousHand = error.getPreviousHand();
            sendConfirmation(client);
            return false;
        }
        step = Step.DONE;
        String restored = result.restoredDirection() == null ? "" : "\nРука " + result.restoredDirection()
                + " автоматически восстановлена из оставшихся карт: " + result.restoredHand() + ".";
        TournamentMessages.send(client, chatId, "Рука " + direction + " сдачи " + boardNumber + " сохранена." + restored);
        return true;
    }

    private InlineKeyboardButton button(String text, String value) {
        return InlineKeyboardButton.builder().text(text).callbackData(buttonToken + value).build();
    }

    private void sendButtons(TelegramClient client, String text, InlineKeyboardRow row) throws TelegramApiException {
        client.execute(SendMessage.builder().chatId(chatId).text(text)
                .replyMarkup(InlineKeyboardMarkup.builder().keyboard(List.of(row)).build()).build());
    }

    private enum Step { BOARD, SIDE, HAND, CONFIRM, DONE }
}
