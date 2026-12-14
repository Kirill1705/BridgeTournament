package thor.bridge_tournament.mcp.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.methods.groupadministration.GetChat;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.api.objects.Update;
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
import thor.bridge_tournament.core.service.TelegramAccountChangeService;
import thor.bridge_tournament.mcp.McpApplication;
import thor.bridge_tournament.presentation.telegram.handler.TelegramPreSessionHandler;

import java.util.List;
import java.util.UUID;

@Component
@Profile(McpApplication.PROFILE)
public class McpTelegramConsentHandler implements TelegramPreSessionHandler {
    private static final Logger LOG = LoggerFactory.getLogger(McpTelegramConsentHandler.class);
    private static final String CALLBACK_PREFIX = "mcp:";
    private static final String ALLOW = "allow";
    private static final String DENY = "deny";
    private static final String PRIVATE = "private";
    private static final String EXPIRED = "Запрос уже обработан или истёк. Начните подключение заново.";

    private final McpLoginRequests logins;
    private final UserIdentityService identities;
    private final TelegramAccountChangeService contacts;

    public McpTelegramConsentHandler(McpLoginRequests logins, UserIdentityService identities, TelegramAccountChangeService contacts) {
        this.logins = logins;
        this.identities = identities;
        this.contacts = contacts;
    }

    public void requestConsent(McpLoginRequests.Challenge challenge, String username, String scope, TelegramClient client) {
        contacts.findKnownChat(username).ifPresent(telegramId -> {
            try {
                ChatFullInfo chat = client.execute(GetChat.builder().chatId(telegramId).build());
                if (chat == null || !PRIVATE.equals(chat.getType()) || !usernameMatches(chat, username)) return;
                UUID userId = linkedUser(telegramId);
                boolean writable = McpSecurity.READ_WRITE_SCOPE.equals(scope);
                if (userId == null && !writable) return;
                if (logins.bindRecipient(challenge.id(), telegramId, userId)) {
                    sendConsent(client, telegramId, challenge, writable);
                    LOG.info("mcp_login_consent_sent telegram_id={} actor_id={} scope={}", telegramId, userId, scope);
                }
            } catch (TelegramApiException error) {
                logins.clearUnsent(challenge.id());
                LOG.warn("mcp_login_consent_delivery_failed telegram_id={} scope={} error_type={}",
                        telegramId, scope, error.getClass().getSimpleName());
            }
        });
    }

    public UUID linkedUser(long telegramId) {
        ExternalIdentity identity = new ExternalIdentity(IdentityProvider.TELEGRAM, Long.toString(telegramId));
        UserTournamentContextDto context = identities.getTournamentContexts(List.of(identity)).get(identity);
        return context == null ? null : context.userId();
    }

    @Override
    public boolean canHandle(Update update) {
        return update.hasCallbackQuery() && update.getCallbackQuery().getData() != null
                && update.getCallbackQuery().getData().startsWith(CALLBACK_PREFIX);
    }

    @Override
    public void handle(Update update, TelegramClient client) throws TelegramApiException {
        CallbackQuery callback = update.getCallbackQuery();
        String[] parts = callback.getData().split(":", 3);
        UUID id = parts.length == 3 ? parseId(parts[2]) : null;
        boolean allow = parts.length == 3 && ALLOW.equals(parts[1]);
        boolean accepted = id != null && (allow || DENY.equals(parts[1])) && callback.getFrom() != null
                && callback.getMessage() != null && PRIVATE.equals(callback.getMessage().getChat().getType())
                && callback.getFrom().getId().equals(callback.getMessage().getChatId())
                && logins.decide(id, callback.getFrom().getId(), allow);
        LOG.info("mcp_login_consent_decided telegram_id={} decision={} accepted={}",
                callback.getFrom() == null ? null : callback.getFrom().getId(),
                allow ? ALLOW : parts.length == 3 && DENY.equals(parts[1]) ? DENY : "invalid", accepted);
        String text = accepted ? (allow ? "Доступ разрешён." : "Доступ отклонён.") : EXPIRED;
        client.execute(AnswerCallbackQuery.builder().callbackQueryId(callback.getId()).text(text).showAlert(true).build());
    }

    private static boolean usernameMatches(ChatFullInfo chat, String username) {
        return username.equals(TelegramAccountChangeService.normalizeUsername(chat.getUserName())) || (chat.getActiveUsernames() != null
                && chat.getActiveUsernames().stream().map(TelegramAccountChangeService::normalizeUsername).anyMatch(username::equals));
    }

    private static void sendConsent(TelegramClient client, long telegramId, McpLoginRequests.Challenge challenge,
                                    boolean writable) throws TelegramApiException {
        InlineKeyboardRow buttons = new InlineKeyboardRow(
                button("Разрешить", ALLOW, challenge.id()), button("Отклонить", DENY, challenge.id()));
        client.execute(SendMessage.builder().chatId(telegramId)
                .text("Агент запрашивает доступ на %s турниров, доступных вашему профилю.\n\n"
                        .formatted(writable ? "просмотр и изменение" : "просмотр")
                        + "Код запроса: " + challenge.userCode()
                        + ". Разрешайте доступ, если сами начали подключение и код совпадает с тем, который показал агент.")
                .replyMarkup(new InlineKeyboardMarkup(List.of(buttons))).build());
    }

    private static InlineKeyboardButton button(String label, String action, UUID id) {
        return InlineKeyboardButton.builder().text(label).callbackData(CALLBACK_PREFIX + action + ":" + id).build();
    }

    private static UUID parseId(String text) {
        try {
            return UUID.fromString(text);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }
}
