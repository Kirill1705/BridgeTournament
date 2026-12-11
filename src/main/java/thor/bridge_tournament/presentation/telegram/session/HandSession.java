package thor.bridge_tournament.presentation.telegram.session;

import lombok.extern.slf4j.Slf4j;
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageText;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.domain.board.Direction;
import thor.bridge_tournament.core.exception.DomainException;
import thor.bridge_tournament.presentation.DomainErrorMessages;
import thor.bridge_tournament.core.exception.HandConflictConfirmationRequiredException;
import thor.bridge_tournament.core.exception.HandOverwriteConfirmationRequiredException;
import thor.bridge_tournament.core.port.dto.board.BoardHandConflictDto;
import thor.bridge_tournament.core.port.dto.board.BoardHandContextDto;
import thor.bridge_tournament.core.port.input.BoardDealService;
import thor.bridge_tournament.presentation.telegram.HandPhotos;
import thor.bridge_tournament.presentation.telegram.BoardLookupMode;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
public class HandSession implements UserSession {
    private static final String CANCEL_HINT = " Отмена: /cancel.";
    private static final String RECOGNITION_UNAVAILABLE = "Распознавание фото сейчас недоступно. Введите карты текстом или повторите попытку позже.";
    private static final String CANCEL_CONFLICT = "cancel-conflict";
    private static final String CLEAR_CONFLICTS = "clear-conflicts";
    private static final String CLEAR_ALL = "clear-all";
    private final BoardDealService service;
    private final HandPhotos photos;
    private final UUID userId;
    private final BoardHandContextDto context;
    private final long telegramUserId;
    private final long chatId;
    private final BoardSelectionInput boardInput;
    private Step step = Step.BOARD;
    private BoardSelectionInput.Selection selected;
    private Direction direction;
    private String previousHand;
    private String buttonToken = UUID.randomUUID() + ":";
    private String commandPhoto;
    private String photoAttempt;
    private PhotoHandReview pendingPhoto;
    private PendingConflict pendingConflict;
    private boolean cancelled;

    public HandSession(BoardDealService service, HandPhotos photos, UUID userId, BoardHandContextDto context, Update update,
                            BoardLookupMode mode) {
        this.service = service;
        this.photos = photos;
        this.userId = userId;
        this.context = context;
        this.telegramUserId = TelegramUtils.getUser(update).getId();
        this.chatId = TelegramUtils.getChatId(update);
        this.boardInput = new BoardSelectionInput(context, chatId, mode);
        this.commandPhoto = HandPhotos.fileId(update).orElse(null);
    }

    public void sendBoardPrompt(TelegramClient client) throws TelegramApiException {
        boardInput.sendPrompt(client);
    }

    @Override
    public synchronized boolean useBackgroundWorker(Update update) {
        if (step == Step.HAND) return HandPhotos.fileId(update).isPresent();
        if (commandPhoto == null || !update.hasCallbackQuery()) return false;
        String data = update.getCallbackQuery().getData();
        return data != null && data.startsWith(buttonToken)
                && (step == Step.SIDE || step == Step.CONFIRM && data.equals(buttonToken + "yes"));
    }

    @Override
    public synchronized void cancel() {
        cancelled = true;
        discardPhotoAttempt();
    }

    @Override
    public boolean handleMessage(Update update, TelegramClient client) {
        if (TelegramUtils.getUser(update).getId() != telegramUserId || TelegramUtils.getChatId(update) != chatId) return false;
        try {
            String photo;
            String requestId;
            synchronized (this) {
                if (cancelled || step == Step.DONE) return true;
                if (step == Step.BOARD) {
                    Optional<BoardSelectionInput.Selection> selection = boardInput.handle(update, client);
                    if (selection.isEmpty()) return false;
                    selected = selection.get();
                    step = Step.SIDE;
                    var buttons = new InlineKeyboardRow();
                    for (Direction side : Direction.values()) buttons.add(button(side.name(), side.name()));
                    sendButtons(client, "Для " + selected.label() + " выберите сторону руки." + CANCEL_HINT, buttons);
                    return false;
                }
                if (update.hasCallbackQuery()) {
                    if (handleButton(update, client)) return true;
                    if (step != Step.HAND || commandPhoto == null) return false;
                    photo = commandPhoto;
                    commandPhoto = null;
                } else {
                    if (step != Step.HAND || !update.hasMessage()) return false;
                    photo = HandPhotos.fileId(update).orElse(null);
                    if (photo == null) return update.getMessage().hasText()
                            && save(client, update.getMessage().getText().strip());
                }
                discardPhotoAttempt();
                requestId = UUID.randomUUID().toString();
                log.info("Hand photo request_id={} event=accepted source={} selection={} direction={} update_id={}",
                        requestId, update.hasCallbackQuery() ? "command_caption" : "photo_message",
                        selected.label(), direction, update.getUpdateId());
                step = Step.RECOGNIZING;
            }
            HandPhotos.RecognitionResult recognized;
            try {
                recognized = photos.recognize(requestId, photo, client);
            } catch (HandPhotos.UnavailableException error) {
                return finishUnavailable(client, requestId);
            }
            return finishRecognition(client, requestId, recognized);
        } catch (TelegramApiException error) {
            throw new RuntimeException(error);
        }
    }

    private boolean handleButton(Update update, TelegramClient client) throws TelegramApiException {
        client.execute(AnswerCallbackQuery.builder().callbackQueryId(update.getCallbackQuery().getId()).build());
        String data = update.getCallbackQuery().getData();
        if (data == null || !data.startsWith(buttonToken)) return false;
        String value = data.substring(buttonToken.length());
        if (step == Step.PHOTO_REVIEW) return handlePhotoButton(client, update, value);
        if (step == Step.HAND_CONFLICT) return handleConflictButton(client, value);
        if (step == Step.SIDE) {
            direction = Arrays.stream(Direction.values()).filter(side -> side.name().equals(value)).findFirst().orElse(null);
            if (direction == null) return false;
            previousHand = selected.byId() ? service.getHandForEntry(userId, selected.value(), direction)
                    : service.getHandForEntry(userId, context.tournamentId(), selected.value(), direction);
            if (previousHand == null) sendHandPrompt(client);
            else sendConfirmation(client);
        } else if (step == Step.CONFIRM) {
            if (value.equals("no")) {
                discardPhotoAttempt();
                step = Step.DONE;
                TournamentMessages.send(client, chatId, "Перезапись отменена.");
                return true;
            }
            if (value.equals("yes")) sendHandPrompt(client);
        }
        return false;
    }

    private synchronized boolean finishUnavailable(TelegramClient client, String requestId) throws TelegramApiException {
        if (cancelled) return true;
        step = Step.HAND;
        photoAttempt = requestId;
        log.info("Hand photo request_id={} dialogue_outcome=unavailable", requestId);
        TournamentMessages.send(client, chatId, RECOGNITION_UNAVAILABLE);
        return false;
    }

    private synchronized boolean finishRecognition(TelegramClient client, String requestId,
                                                    HandPhotos.RecognitionResult recognized) throws TelegramApiException {
        if (cancelled) {
            photos.discardCapture(requestId);
            log.info("Hand photo request_id={} dialogue_outcome=cancelled", requestId);
            return true;
        }
        step = Step.HAND;
        photoAttempt = requestId;
        switch (recognized) {
            case HandPhotos.RejectedRecognition rejected -> {
                OptionalInt count = rejected.recognizedCardCount();
                String details = count.isPresent() ? " Распознано " + count.getAsInt() + " из 13 карт." : "";
                log.info("Hand photo request_id={} dialogue_outcome=not_recognized recognized_cards={}", requestId, count.orElse(-1));
                TournamentMessages.send(client, chatId, "Рука не распознана." + details
                        + " Пришлите другое фото или введите карты текстом.");
            }
            case HandPhotos.Recognition result -> {
                double threshold = photos.getAttentionThreshold();
                PhotoHandReview photo = new PhotoHandReview(requestId, result, threshold);
                String nextToken = UUID.randomUUID() + ":";
                client.execute(SendMessage.builder().chatId(chatId).text(photo.text()).replyMarkup(photo.keyboard(nextToken)).build());
                buttonToken = nextToken;
                pendingPhoto = photo;
                step = Step.PHOTO_REVIEW;
                log.info("Hand photo request_id={} dialogue_outcome=awaiting_confirmation attention_threshold={}", requestId, threshold);
            }
        }
        return false;
    }

    private boolean handlePhotoButton(TelegramClient client, Update update, String value) throws TelegramApiException {
        PhotoHandReview photo = pendingPhoto;
        if (photo.isEditing() || PhotoHandReview.EDIT.equals(value)) {
            PhotoHandReview next = photo.choose(value);
            if (next != photo) {
                String nextToken = UUID.randomUUID() + ":";
                client.execute(EditMessageText.builder().chatId(chatId).messageId(update.getCallbackQuery().getMessage().getMessageId())
                        .text(next.text()).replyMarkup(next.keyboard(nextToken)).build());
                pendingPhoto = next;
                buttonToken = nextToken;
            }
            return false;
        }
        return switch (value) {
            case PhotoHandReview.CONFIRM -> saveRecognizedPhoto(client, photo);
            case PhotoHandReview.CANCEL -> {
                discardPhotoAttempt();
                pendingPhoto = null;
                step = Step.DONE;
                log.info("Hand photo request_id={} dialogue_outcome=cancelled", photo.requestId());
                TournamentMessages.send(client, chatId, "Ввод руки отменён.");
                yield true;
            }
            case PhotoHandReview.RETRY -> {
                discardPhotoAttempt();
                log.info("Hand photo request_id={} dialogue_outcome=retry", photo.requestId());
                sendHandPrompt(client);
                yield false;
            }
            default -> false;
        };
    }

    private boolean saveRecognizedPhoto(TelegramClient client, PhotoHandReview photo) throws TelegramApiException {
        try {
            boolean saved = save(client, photo.hand().toPbn());
            pendingPhoto = null;
            String outcome = switch (step) {
                case DONE -> "saved";
                case HAND_CONFLICT -> "conflict_confirmation_required";
                default -> "overwrite_confirmation_required";
            };
            log.info("Hand photo request_id={} dialogue_outcome={}", photo.requestId(), outcome);
            return saved;
        } catch (DomainException error) {
            log.info("Hand photo request_id={} dialogue_outcome=board_validation_rejected", photo.requestId());
            TournamentMessages.send(client, chatId, "Рука не сохранена. " + DomainErrorMessages.describe(error));
            if (!photo.corrected()) sendHandPrompt(client);
            return false;
        }
    }

    private void sendHandPrompt(TelegramClient client) throws TelegramApiException {
        pendingPhoto = null;
        pendingConflict = null;
        step = Step.HAND;
        buttonToken = UUID.randomUUID() + ":";
        if (commandPhoto != null) return;
        TournamentMessages.send(client, chatId, "Введите 13 карт руки " + direction
                + " или пришлите её фото. Формат текста — пика.черва.бубна.трефа. Десятка — T, ренонс — пустая часть между точками.\n"
                + "Примеры:\nAK54.QJT5.65.KJ2\nAT64..J9854.KQJ6 (ренонс в червах)." + CANCEL_HINT);
    }

    private void sendConfirmation(TelegramClient client) throws TelegramApiException {
        buttonToken = UUID.randomUUID() + ":";
        step = Step.CONFIRM;
        sendButtons(client, "Рука " + direction + " " + selected.label() + " уже заполнена.\nСейчас: "
                        + previousHand + "\nПерезаписать?" + CANCEL_HINT,
                new InlineKeyboardRow(button("Да", "yes"), button("Нет", "no")));
    }

    private boolean save(TelegramClient client, String hand) throws TelegramApiException {
        return save(client, hand, null);
    }

    private boolean save(TelegramClient client, String hand, BoardHandConflictDto.Confirmation confirmation) throws TelegramApiException {
        boolean restored = false;
        try {
            if (confirmation == null) {
                restored = selected.byId() ? service.setHand(userId, selected.value(), direction, hand, previousHand)
                        : service.setHand(userId, context.tournamentId(), selected.value(), direction, hand, previousHand);
            } else if (selected.byId()) {
                service.resolveHandConflict(userId, selected.value(), direction, hand, previousHand, confirmation);
            } else {
                service.resolveHandConflict(userId, context.tournamentId(), selected.value(), direction, hand, previousHand, confirmation);
            }
        } catch (HandOverwriteConfirmationRequiredException error) {
            previousHand = error.getPreviousHand();
            pendingConflict = null;
            sendConfirmation(client);
            return false;
        } catch (HandConflictConfirmationRequiredException error) {
            sendConflictPrompt(client, hand, error.getConflict(), confirmation != null);
            return false;
        }
        pendingConflict = null;
        step = Step.DONE;
        if (photoAttempt != null) {
            photos.acceptCapture(photoAttempt, hand);
            photoAttempt = null;
        }
        String restoration = restored ? "\nЧетвёртая рука автоматически восстановлена." : "";
        TournamentMessages.send(client, chatId, "Рука " + direction + " " + selected.label() + " сохранена." + restoration);
        return true;
    }

    private void sendConflictPrompt(TelegramClient client, String hand, BoardHandConflictDto conflict, boolean changed)
            throws TelegramApiException {
        String sides = conflict.directions().stream().sorted().map(Direction::name).collect(Collectors.joining(", "));
        String affected = conflict.directions().size() == 1 ? "записанной рукой " : "записанными руками ";
        String nextToken = UUID.randomUUID() + ":";
        sendButtons(client, (changed ? "Расклад изменился. Проверьте новый конфликт.\n" : "")
                        + "Введённая рука " + direction + " конфликтует с " + affected + sides
                        + ".\nПри очистке введённая рука будет сохранена, а минимакс сброшен.",
                new InlineKeyboardRow(button(nextToken, "Отмена", CANCEL_CONFLICT)),
                new InlineKeyboardRow(button(nextToken, "Очистить конфликтующие руки", CLEAR_CONFLICTS)),
                new InlineKeyboardRow(button(nextToken, "Очистить все руки", CLEAR_ALL)));
        pendingConflict = new PendingConflict(hand, conflict);
        buttonToken = nextToken;
        step = Step.HAND_CONFLICT;
    }

    private boolean handleConflictButton(TelegramClient client, String value) throws TelegramApiException {
        if (CANCEL_CONFLICT.equals(value)) {
            discardPhotoAttempt();
            pendingConflict = null;
            step = Step.DONE;
            TournamentMessages.send(client, chatId, "Ввод руки отменён.");
            return true;
        }
        BoardHandConflictDto.Resolution resolution = switch (value) {
            case CLEAR_CONFLICTS -> BoardHandConflictDto.Resolution.CLEAR_CONFLICTS;
            case CLEAR_ALL -> BoardHandConflictDto.Resolution.CLEAR_ALL;
            default -> null;
        };
        if (resolution == null) return false;
        try {
            return save(client, pendingConflict.hand(), new BoardHandConflictDto.Confirmation(pendingConflict.conflict(), resolution));
        } catch (DomainException error) {
            TournamentMessages.send(client, chatId, "Рука не сохранена. " + DomainErrorMessages.describe(error));
            sendHandPrompt(client);
            return false;
        }
    }

    private void discardPhotoAttempt() {
        if (photoAttempt == null) return;
        photos.discardCapture(photoAttempt);
        photoAttempt = null;
    }

    private InlineKeyboardButton button(String text, String value) {
        return button(buttonToken, text, value);
    }

    private InlineKeyboardButton button(String token, String text, String value) {
        return InlineKeyboardButton.builder().text(text).callbackData(token + value).build();
    }

    private void sendButtons(TelegramClient client, String text, InlineKeyboardRow... rows) throws TelegramApiException {
        client.execute(SendMessage.builder().chatId(chatId).text(text)
                .replyMarkup(InlineKeyboardMarkup.builder().keyboard(List.of(rows)).build()).build());
    }

    private record PendingConflict(String hand, BoardHandConflictDto conflict) { }

    private enum Step { BOARD, SIDE, HAND, CONFIRM, RECOGNIZING, PHOTO_REVIEW, HAND_CONFLICT, DONE }
}
