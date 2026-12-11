package thor.bridge_tournament.mcp.write;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.mcp.McpApplication;
import thor.bridge_tournament.mcp.McpToolCatalog.ToolError;
import thor.bridge_tournament.presentation.telegram.handler.TelegramPreSessionHandler;

import java.util.List;
import java.util.UUID;

@Component
@Profile(McpApplication.PROFILE)
public class McpTelegramChanges implements TelegramPreSessionHandler {
    private static final String PREFIX = "mcp-change:";
    private final McpChangeApprovals approvals;
    private final UserIdentityService identities;
    private final TelegramClient client;

    public McpTelegramChanges(McpChangeApprovals approvals, UserIdentityService identities, TelegramClient client) {
        this.approvals = approvals;
        this.identities = identities;
        this.client = client;
    }

    public McpChangeApprovals.View request(UUID actor, UUID id) {
        long telegramId = telegramId(actor);
        approvals.send(actor, id, telegramId, plan -> {
            InlineKeyboardButton approve = InlineKeyboardButton.builder().text("Подтвердить").callbackData(PREFIX + "yes:" + id).build();
            InlineKeyboardButton reject = InlineKeyboardButton.builder().text("Отклонить").callbackData(PREFIX + "no:" + id).build();
            try {
                client.execute(SendMessage.builder().chatId(telegramId)
                        .text("Подтвердите изменение, запрошенное через MCP.\n\n" + plan.summary())
                        .replyMarkup(new InlineKeyboardMarkup(List.of(new InlineKeyboardRow(approve, reject)))).build());
            } catch (TelegramApiException ignored) {
                throw new ToolError("TELEGRAM_UNAVAILABLE", "Не удалось доставить запрос подтверждения в Telegram.");
            }
        });
        return approvals.view(actor, id);
    }

    public long telegramId(UUID actor) {
        ExternalIdentity identity = identities.findLinkedAccount(actor, IdentityProvider.TELEGRAM)
                .orElseThrow(() -> new ToolError("TELEGRAM_REQUIRED", "Для этого действия нужен привязанный Telegram."));
        try {
            return Long.parseLong(identity.externalId());
        } catch (NumberFormatException ignored) {
            throw new ToolError("TELEGRAM_REQUIRED", "Для этого действия нужен привязанный Telegram.");
        }
    }

    @Override
    public boolean canHandle(Update update) {
        return update.hasCallbackQuery() && update.getCallbackQuery().getData() != null
                && update.getCallbackQuery().getData().startsWith(PREFIX);
    }

    @Override
    public void handle(Update update, TelegramClient telegram) throws TelegramApiException {
        CallbackQuery callback = update.getCallbackQuery();
        String[] parts = callback.getData().split(":", 3);
        boolean accepted = false;
        try {
            if (parts.length == 3 && List.of("yes", "no").contains(parts[1]) && callback.getFrom() != null
                    && callback.getMessage() != null && callback.getFrom().getId().equals(callback.getMessage().getChatId())) {
                accepted = approvals.decide(UUID.fromString(parts[2]), callback.getFrom().getId(), "yes".equals(parts[1]));
            }
        } catch (IllegalArgumentException ignored) {
            accepted = false;
        }
        telegram.execute(AnswerCallbackQuery.builder().callbackQueryId(callback.getId())
                .text(accepted ? ("yes".equals(parts[1]) ? "Изменение подтверждено." : "Изменение отклонено.")
                        : "Запрос недоступен или уже обработан.").showAlert(true).build());
    }
}
