package thor.bridge_tournament.web;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.presentation.telegram.handler.TelegramPreSessionHandler;

import java.util.List;
import java.util.UUID;

@Component
public class TelegramLogin implements TelegramPreSessionHandler {
    public static final String LINK_PREFIX = "web_";
    private static final String START = "/start " + LINK_PREFIX;
    private static final String CALLBACK = "web-login:";
    private static final String ALLOW = CALLBACK + "yes:";
    private static final String DENY = CALLBACK + "no:";
    private static final String PRIVATE = "private";
    private static final String EXPIRED = "Запрос недоступен. Начните вход заново на сайте.";
    private static final Logger LOG = LoggerFactory.getLogger(TelegramLogin.class);
    private final LoginRequests requests;

    public TelegramLogin(LoginRequests requests) {
        this.requests = requests;
    }

    @Override
    public boolean canHandle(Update update) {
        if (update.hasCallbackQuery()) {
            String data = update.getCallbackQuery().getData();
            return data != null && data.startsWith(CALLBACK);
        }
        return update.hasMessage() && update.getMessage().hasText() && update.getMessage().getText().startsWith(START);
    }

    @Override
    public void handle(Update update, TelegramClient client) throws TelegramApiException {
        if (update.hasCallbackQuery()) {
            answer(update.getCallbackQuery(), client);
            return;
        }
        Message message = update.getMessage();
        User sender = message.getFrom();
        if (sender == null || !PRIVATE.equals(message.getChat().getType()) || !sender.getId().equals(message.getChatId())) return;
        UUID id = parse(message.getText().substring(START.length()));
        LoginRequests.Prompt prompt = id == null ? null : requests.bind(id, sender.getId());
        if (prompt == null) {
            client.execute(SendMessage.builder().chatId(sender.getId()).text(EXPIRED).build());
            return;
        }
        String question = switch (prompt.purpose()) {
            case LOGIN -> "Вход в BridgeTournament на новом устройстве. Браузер останется авторизованным.";
            case ADD_PASSWORD -> "Установить пароль для вашего профиля BridgeTournament? С ним можно будет войти без Telegram.";
            case LINK_TELEGRAM -> "Привязать этот Telegram к профилю BridgeTournament? Вы сможете входить в него через Telegram.";
        };
        String approve = switch (prompt.purpose()) {
            case LOGIN -> "Подтвердить вход";
            case ADD_PASSWORD -> "Установить пароль";
            case LINK_TELEGRAM -> "Привязать Telegram";
        };
        var buttons = new InlineKeyboardRow(
                InlineKeyboardButton.builder().text(approve).callbackData(ALLOW + id).build(),
                InlineKeyboardButton.builder().text("Отклонить").callbackData(DENY + id).build());
        client.execute(SendMessage.builder().chatId(sender.getId())
                .text(question + "\n\nКод на сайте — " + prompt.comparison()
                        + ".\n\nПодтвердите, только если сами начали это действие на сайте и видите там тот же код.")
                .replyMarkup(new InlineKeyboardMarkup(List.of(buttons))).build());
        LOG.info("web_telegram_prompt_sent request_id={} telegram_id={}", prompt.requestId(), sender.getId());
    }

    private void answer(CallbackQuery callback, TelegramClient client) throws TelegramApiException {
        String data = callback.getData();
        boolean allow = data.startsWith(ALLOW);
        UUID id = allow || data.startsWith(DENY) ? parse(data.substring(data.lastIndexOf(':') + 1)) : null;
        User sender = callback.getFrom();
        boolean accepted = id != null && sender != null && callback.getMessage() != null
                && PRIVATE.equals(callback.getMessage().getChat().getType())
                && sender.getId().equals(callback.getMessage().getChatId())
                && requests.decide(id, sender.getId(), sender.getUserName(), allow);
        String text = !accepted ? EXPIRED : allow ? "Запрос подтверждён. Вернитесь на сайт." : "Запрос отклонён.";
        client.execute(AnswerCallbackQuery.builder().callbackQueryId(callback.getId()).text(text).showAlert(true).build());
    }

    private static UUID parse(String value) {
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }
}
