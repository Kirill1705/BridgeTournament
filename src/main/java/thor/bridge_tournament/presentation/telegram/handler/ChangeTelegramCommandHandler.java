package thor.bridge_tournament.presentation.telegram.handler;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.methods.groupadministration.GetChat;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.api.objects.chat.ChatFullInfo;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.port.output.repository.TelegramAccountChangeRepository.Change;
import thor.bridge_tournament.core.service.TelegramAccountChangeService;
import thor.bridge_tournament.core.service.TelegramAccountChangeService.Decision;
import thor.bridge_tournament.presentation.telegram.TelegramAccountTransferred;
import thor.bridge_tournament.presentation.telegram.TelegramCommand;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;
import thor.bridge_tournament.presentation.telegram.session.TextInputSession;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Component
@RequiredArgsConstructor
public class ChangeTelegramCommandHandler implements CommandHandler, TelegramPreSessionHandler {
    private static final String PREFIX = "tg-change:";
    private static final String CONFIRM = "yes:";
    private static final String DECLINE = "no:";
    private static final String PRIVATE = "private";
    private static final String UNAVAILABLE = "Запрос на смену Telegram недоступен или истёк.";
    private final TelegramAccountChangeService changes;
    private final ApplicationEventPublisher events;
    private final Map<Long, Optional<String>> observedContacts = new ConcurrentHashMap<>();

    @Override
    public TelegramCommand getCommand() {
        return TelegramCommand.CHANGE_TELEGRAM_ACCOUNT;
    }

    @Override
    public String getDescription() {
        return "Сменить Telegram";
    }

    @Override
    public Optional<UserSession> handle(Update update, TelegramClient client, UUID userId) throws TelegramApiException {
        long chatId = TelegramUtils.getChatId(update);
        long telegramId = TelegramUtils.getUser(update).getId();
        if (chatId != telegramId) {
            TournamentMessages.send(client, chatId, "Для смены аккаунта откройте /profile в личном чате с ботом.");
            return Optional.empty();
        }
        TournamentMessages.send(client, chatId, "Введите @username нового Telegram-аккаунта.");
        return Optional.of(new TextInputSession(update, (input, response) -> {
            Change change = changes.request(userId, telegramId, input);
            boolean notified = notifyKnownContact(change, response);
            String next = notified
                    ? "Подтвердите смену в личном чате с ботом на новом аккаунте."
                    : "Отправьте боту /start с нового аккаунта, чтобы он получил ID чата и прислал кнопку подтверждения.";
            TournamentMessages.send(response, chatId, next + "\nЗапрос действует один час.");
        }));
    }

    @Override
    public void observe(Update update, TelegramClient client) {
        if (!update.hasMessage() || !PRIVATE.equals(update.getMessage().getChat().getType())) return;
        User sender = update.getMessage().getFrom();
        if (sender == null || !sender.getId().equals(update.getMessage().getChatId())) return;
        long telegramId = sender.getId();
        Optional<String> username = Optional.ofNullable(TelegramAccountChangeService.normalizeUsername(sender.getUserName()));
        observedContacts.compute(telegramId, (id, previous) -> {
            if (!username.equals(previous)) changes.rememberContact(id, username.orElse(null));
            return username;
        });
        for (Change change : changes.findWaiting(username.orElse(null))) {
            notify(change, telegramId, client);
        }
    }

    @Override
    public boolean canHandle(Update update) {
        if (!update.hasCallbackQuery()) return false;
        String data = update.getCallbackQuery().getData();
        return data != null && data.startsWith(PREFIX);
    }

    @Override
    public void handle(Update update, TelegramClient client) throws TelegramApiException {
        CallbackQuery callback = update.getCallbackQuery();
        if (callback.getFrom() == null || callback.getMessage() == null
                || !PRIVATE.equals(callback.getMessage().getChat().getType())
                || !callback.getFrom().getId().equals(callback.getMessage().getChatId())) {
            answer(client, callback, UNAVAILABLE);
            return;
        }
        String action = callback.getData().substring(PREFIX.length());
        boolean confirmed = action.startsWith(CONFIRM);
        if (!confirmed && !action.startsWith(DECLINE)) {
            answer(client, callback, UNAVAILABLE);
            return;
        }
        UUID id;
        try {
            id = UUID.fromString(action.substring((confirmed ? CONFIRM : DECLINE).length()));
        } catch (IllegalArgumentException error) {
            answer(client, callback, UNAVAILABLE);
            return;
        }
        User sender = callback.getFrom();
        Decision decision;
        try {
            decision = changes.decide(id, sender.getId(), sender.getUserName(), confirmed);
        } catch (DomainValidationException error) {
            answer(client, callback, error.getMessage());
            return;
        }
        if (confirmed) {
            Change change = decision.change();
            events.publishEvent(new TelegramAccountTransferred(change.previousTelegramId(), sender.getId(),
                    change.targetUsername(), decision.mergedProfile()));
        }
        answer(client, callback, confirmed ? "Профиль привязан к этому Telegram-аккаунту." : "Смена аккаунта отклонена.");
    }

    private boolean notifyKnownContact(Change change, TelegramClient client) {
        Optional<Long> contact = changes.findKnownChat(change.targetUsername());
        if (contact.isEmpty()) return false;
        long telegramId = contact.get();
        try {
            ChatFullInfo chat = client.execute(GetChat.builder().chatId(telegramId).build());
            return chat != null && PRIVATE.equals(chat.getType())
                    && change.targetUsername().equals(TelegramAccountChangeService.normalizeUsername(chat.getUserName()))
                    && notify(change, telegramId, client);
        } catch (TelegramApiException error) {
            log.debug("Не удалось проверить личный чат для смены Telegram-аккаунта", error);
            return false;
        }
    }

    private boolean notify(Change change, long telegramId, TelegramClient client) {
        if (!changes.claimNotification(change, telegramId)) return false;
        InlineKeyboardRow buttons = new InlineKeyboardRow(
                InlineKeyboardButton.builder().text("Подтвердить").callbackData(PREFIX + CONFIRM + change.id()).build(),
                InlineKeyboardButton.builder().text("Отклонить").callbackData(PREFIX + DECLINE + change.id()).build());
        try {
            client.execute(SendMessage.builder().chatId(telegramId)
                    .text("Профиль %s запрашивает перенос на этот Telegram-аккаунт.\n\n"
                            .formatted(change.sourceLabel())
                            + "Если здесь уже есть профиль, подтверждение объединит историю и права обоих профилей. "
                            + "Имя, фамилия, разряд и настройки сохранятся с исходного аккаунта.")
                    .replyMarkup(InlineKeyboardMarkup.builder().keyboard(List.of(buttons)).build()).build());
            return true;
        } catch (TelegramApiException error) {
            changes.releaseNotification(change.id(), telegramId);
            log.debug("Не удалось отправить подтверждение смены Telegram-аккаунта", error);
            return false;
        }
    }

    private void answer(TelegramClient client, CallbackQuery callback, String text) throws TelegramApiException {
        client.execute(AnswerCallbackQuery.builder().callbackQueryId(callback.getId())
                .text(TournamentMessages.shorten(text, 200)).showAlert(true).build());
    }
}
