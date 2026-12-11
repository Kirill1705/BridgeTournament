package thor.bridge_tournament.mcp.auth;

import org.springframework.context.annotation.Profile;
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
import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.port.dto.UserTournamentContextDto;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.mcp.McpApplication;
import thor.bridge_tournament.presentation.telegram.handler.TelegramPreSessionHandler;

import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

@Component
@Profile(McpApplication.PROFILE)
public class McpTelegramConsentHandler implements TelegramPreSessionHandler {
    public static final String DEEP_LINK_PREFIX = "mcp_";
    private static final String START_PREFIX = "/start " + DEEP_LINK_PREFIX;
    private static final String CALLBACK_PREFIX = "mcp:";
    private static final String ALLOW = "allow";
    private static final String DENY = "deny";
    private static final String EXPIRED = "Запрос уже обработан или истёк. Начните подключение заново.";
    private static final Pattern USERNAME = Pattern.compile("[a-zA-Z0-9_]{1,32}");

    private final McpLoginRequests logins;
    private final UserIdentityService identities;

    public McpTelegramConsentHandler(McpLoginRequests logins, UserIdentityService identities) {
        this.logins = logins;
        this.identities = identities;
    }

    @Override
    public boolean canHandle(Update update) {
        if (update.hasCallbackQuery()) {
            String data = update.getCallbackQuery().getData();
            return data != null && data.startsWith(CALLBACK_PREFIX);
        }
        return update.hasMessage() && update.getMessage().getText() != null
                && update.getMessage().getText().startsWith(START_PREFIX);
    }

    @Override
    public void handle(Update update, TelegramClient client) throws TelegramApiException {
        if (update.hasCallbackQuery()) {
            answer(update.getCallbackQuery(), client);
            return;
        }
        User sender = update.getMessage().getFrom();
        if (sender == null || !sender.getId().equals(update.getMessage().getChatId())) return;
        UUID id = parseId(update.getMessage().getText().substring(START_PREFIX.length()));
        if (id == null) {
            send(client, sender.getId(), EXPIRED);
            return;
        }
        ExternalIdentity identity = new ExternalIdentity(IdentityProvider.TELEGRAM, sender.getId().toString());
        UserTournamentContextDto context = identities.getTournamentContexts(List.of(identity)).get(identity);
        if ((context == null || context.userId() == null) && !logins.canRegister(id)) {
            send(client, sender.getId(), "Сначала откройте /profile и выберите «Зарегистрироваться». Затем откройте ссылку из браузера ещё раз.");
            return;
        }
        McpLoginRequests.View login = logins.requestConsent(id, sender.getId(), context == null ? null : context.userId(),
                accountName(sender.getFirstName(), sender.getLastName()), sender.getUserName());
        if (login == null) {
            send(client, sender.getId(), EXPIRED);
            return;
        }
        sendConsent(client, sender.getId(), login);
    }

    public void requestThroughBrowser(UUID requestId, String username, TelegramClient client) {
        ExternalIdentity identity = identities.findLinkedAccount(IdentityProvider.TELEGRAM, username).orElse(null);
        if (identity == null) return;
        long telegramId;
        try {
            telegramId = Long.parseLong(identity.externalId());
        } catch (NumberFormatException ignored) {
            return;
        }
        if (telegramId <= 0 || !logins.allowNotification(telegramId)) return;
        UserTournamentContextDto context = identities.getTournamentContexts(List.of(identity)).get(identity);
        if (context == null || context.userId() == null) return;

        try {
            ChatFullInfo chat = client.execute(GetChat.builder().chatId(telegramId).build());
            if (chat == null || !"private".equals(chat.getType()) || !usernameMatches(chat, username)) return;
            McpLoginRequests.View login = logins.openBrowserNotification(requestId, telegramId, context.userId(),
                    accountName(chat.getFirstName(), chat.getLastName()));
            if (login != null) sendConsent(client, telegramId, login);
        } catch (TelegramApiException ignored) {
            logins.resetUnsentNotification(requestId, telegramId);
        }
    }

    public static String normalizeHandle(String username) {
        if (username == null) return null;
        String handle = username.strip().replaceFirst("^@", "");
        return USERNAME.matcher(handle).matches() ? handle.toLowerCase(Locale.ROOT) : null;
    }

    private static boolean usernameMatches(ChatFullInfo chat, String username) {
        return username.equals(normalizeHandle(chat.getUserName())) || (chat.getActiveUsernames() != null
                && chat.getActiveUsernames().stream().map(McpTelegramConsentHandler::normalizeHandle).anyMatch(username::equals));
    }

    private static String accountName(String first, String last) {
        String name = first == null ? "" : first;
        return last == null || last.isBlank() ? name : (name + " " + last).strip();
    }

    private static void sendConsent(TelegramClient client, long telegramId, McpLoginRequests.View login) throws TelegramApiException {
        InlineKeyboardRow buttons = new InlineKeyboardRow(
                button("Разрешить", ALLOW, login.id()), button("Отклонить", DENY, login.id()));
        client.execute(SendMessage.builder().chatId(telegramId)
                .text("Приложение «%s» запрашивает доступ на %s турниров, доступных вашему профилю.\n\n"
                        .formatted(login.clientName(), login.writable() ? "просмотр и изменение" : "просмотр")
                        + "Код запроса: " + login.checkCode()
                        + ". Разрешайте доступ, если сами начали подключение.")
                .replyMarkup(new InlineKeyboardMarkup(List.of(buttons))).build());
    }

    private void answer(CallbackQuery callback, TelegramClient client) throws TelegramApiException {
        String[] parts = callback.getData().split(":", 3);
        UUID id = parts.length == 3 ? parseId(parts[2]) : null;
        boolean allow = parts.length == 3 && ALLOW.equals(parts[1]);
        boolean accepted = id != null && (allow || DENY.equals(parts[1])) && callback.getFrom() != null
                && callback.getMessage() != null && callback.getFrom().getId().equals(callback.getMessage().getChatId())
                && logins.decide(id, callback.getFrom().getId(), allow);
        String text = accepted
                ? (allow ? "Доступ разрешён." : "Доступ отклонён.")
                : EXPIRED;
        client.execute(AnswerCallbackQuery.builder().callbackQueryId(callback.getId()).text(text).showAlert(true).build());
    }

    private static InlineKeyboardButton button(String label, String action, UUID id) {
        return InlineKeyboardButton.builder().text(label).callbackData(CALLBACK_PREFIX + action + ":" + id).build();
    }

    private static void send(TelegramClient client, long chatId, String text) throws TelegramApiException {
        client.execute(SendMessage.builder().chatId(chatId).text(text).build());
    }

    private static UUID parseId(String text) {
        try {
            return UUID.fromString(text);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }
}
