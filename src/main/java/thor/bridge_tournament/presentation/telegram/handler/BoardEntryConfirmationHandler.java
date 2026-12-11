package thor.bridge_tournament.presentation.telegram.handler;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageReplyMarkup;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.port.input.BoardEntryConfirmationService;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.core.port.dto.board.BoardEntryConfirmationOutcome;
import thor.bridge_tournament.presentation.telegram.BoardEntryConfirmationCallback;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;

import java.util.Optional;
import java.util.UUID;

@Component
@Slf4j
@RequiredArgsConstructor
public class BoardEntryConfirmationHandler {
    private final BoardEntryConfirmationService confirmations;
    private final UserIdentityService identities;

    public boolean canHandle(Update update) {
        return update.hasCallbackQuery() && update.getCallbackQuery().getData() != null
                && update.getCallbackQuery().getData().startsWith("entry:");
    }

    public void handle(Update update, TelegramClient client) throws TelegramApiException {
        CallbackQuery callback = update.getCallbackQuery();
        client.execute(AnswerCallbackQuery.builder().callbackQueryId(callback.getId()).build());
        Optional<BoardEntryConfirmationCallback> parsed = BoardEntryConfirmationCallback.parse(callback.getData());
        if (parsed.isEmpty()) {
            return;
        }
        User sender = TelegramUtils.getUser(update);
        Optional<UUID> userId = identities.resolve(new ExternalIdentity(IdentityProvider.TELEGRAM, sender.getId().toString()), sender.getUserName());
        if (userId.isEmpty()) {
            client.execute(SendMessage.builder().chatId(TelegramUtils.getChatId(update))
                    .text("В /profile выберите «Зарегистрироваться».").build());
            return;
        }
        BoardEntryConfirmationCallback decision = parsed.get();
        log.info("board_entry_decision entry_id={} revision={} action={} user_id={} telegram_user_id={}",
                decision.entryId(), decision.revision(), decision.action(), userId.get(), sender.getId());
        BoardEntryConfirmationOutcome outcome = decision.action() == BoardEntryConfirmationCallback.Action.CONFIRM
                ? confirmations.confirm(userId.get(), decision.entryId(), decision.revision())
                : confirmations.reject(userId.get(), decision.entryId(), decision.revision());
        log.info("board_entry_decision_result entry_id={} user_id={} outcome={}", decision.entryId(), userId.get(), outcome);
        try {
            client.execute(EditMessageReplyMarkup.builder().chatId(TelegramUtils.getChatId(update))
                    .messageId(callback.getMessage().getMessageId()).replyMarkup(null).build());
        } catch (TelegramApiException e) {
            log.debug("Решение сохранено, но убрать кнопки подтверждения не удалось", e);
        }
        String text = switch (outcome) {
            case APPROVED -> "Результат сдачи подтверждён.";
            case REJECTED -> "Результат сдачи отклонён.";
            case ALREADY_PROCESSED -> "Этот запрос уже обработан.";
        };
        client.execute(SendMessage.builder().chatId(TelegramUtils.getChatId(update)).text(text).build());
    }
}
