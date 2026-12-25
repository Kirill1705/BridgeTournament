package thor.bridge_tournament.presentation.telegram.handler;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageText;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.output.ConfirmationSender.DirectorInvitation;
import thor.bridge_tournament.core.port.output.TransactionalManager;
import thor.bridge_tournament.core.port.output.repository.DirectorInvitationRepository.Target;
import thor.bridge_tournament.core.service.DirectorInvitationService;
import thor.bridge_tournament.core.service.DirectorInvitationService.Pending;
import thor.bridge_tournament.presentation.telegram.TelegramCommandMenu;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;

import java.util.Optional;
import java.util.UUID;

@Component
@Profile("!local-api")
@ConditionalOnProperty(name = "telegrambots.enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
@Slf4j
public class DirectorInvitationHandler implements TelegramPreSessionHandler {
    private static final String ACCEPT = "td:accept:";
    private static final String DECLINE = "td:decline:";
    private static final String STALE = "Это приглашение уже недействительно.";
    private final DirectorInvitationService invitations;
    private final TransactionalManager transactions;
    private final TelegramClient client;
    private final TelegramCommandMenu menu;

    @EventListener
    public void invite(DirectorInvitation invitation) {
        invitations.issue(invitation).ifPresent(pending -> transactions.afterCommit(() -> send(invitation, pending)));
    }

    private void send(DirectorInvitation invitation, Pending pending) {
        try {
            var buttons = new InlineKeyboardRow(
                    InlineKeyboardButton.builder().text("Принять").callbackData(ACCEPT + pending.token()).build(),
                    InlineKeyboardButton.builder().text("Отклонить").callbackData(DECLINE + pending.token()).build());
            client.execute(SendMessage.builder().chatId(pending.telegramId())
                    .text("Вы судья турнира «" + TournamentMessages.tournamentName(invitation.name()) + "». Сделать его текущим в боте?\n\n"
                            + "При переходе привязка к другому турниру будет снята. "
                            + "При отказе текущий турнир и права судьи сохранятся.")
                    .replyMarkup(InlineKeyboardMarkup.builder().keyboardRow(buttons).build()).build());
            log.info("director_invite_sent tournament_id={} director_id={}", invitation.tournamentId(), invitation.directorId());
        } catch (TelegramApiException | RuntimeException error) {
            log.warn("director_invite_failed tournament_id={} director_id={} error={}",
                    invitation.tournamentId(), invitation.directorId(), error.getClass().getSimpleName());
        }
    }

    @Override
    public boolean canHandle(Update update) {
        String data = update.hasCallbackQuery() ? update.getCallbackQuery().getData() : null;
        return data != null && (data.startsWith(ACCEPT) || data.startsWith(DECLINE));
    }

    @Override
    public void handle(Update update, TelegramClient client) throws TelegramApiException {
        CallbackQuery callback = update.getCallbackQuery();
        String data = callback.getData();
        boolean accept = data.startsWith(ACCEPT);
        Optional<Target> tournament = decide(callback, accept);
        if (tournament.isEmpty()) {
            log.info("director_invite_invalid update_id={} accepted={}", update.getUpdateId(), accept);
            client.execute(AnswerCallbackQuery.builder().callbackQueryId(callback.getId()).text(STALE).build());
            return;
        }
        String name = TournamentMessages.tournamentName(tournament.get().name());
        String text = accept ? "Текущий турнир судьи — «" + name + "». /current"
                : "Переход в «" + name + "» отклонён. Права судьи сохранены.";
        try {
            client.execute(AnswerCallbackQuery.builder().callbackQueryId(callback.getId()).text(TournamentMessages.shorten(text, 200)).build());
        } catch (TelegramApiException error) {
            log.warn("director_invite_ack_failed update_id={}", update.getUpdateId(), error);
        }
        if (accept) menu.refresh(update, client);
        try {
            client.execute(EditMessageText.builder().chatId(callback.getFrom().getId())
                    .messageId(callback.getMessage().getMessageId()).text(text).build());
        } catch (TelegramApiException error) {
            log.warn("director_invite_edit_failed tournament_id={} update_id={}", tournament.get().id(), update.getUpdateId(), error);
            client.execute(SendMessage.builder().chatId(callback.getFrom().getId()).text(text).build());
        }
    }

    private Optional<Target> decide(CallbackQuery callback, boolean accept) {
        if (callback.getFrom() == null || callback.getMessage() == null
                || !callback.getFrom().getId().equals(callback.getMessage().getChatId())
                || !"private".equals(callback.getMessage().getChat().getType())) return Optional.empty();
        UUID token;
        try {
            token = UUID.fromString(callback.getData().substring((accept ? ACCEPT : DECLINE).length()));
        } catch (IllegalArgumentException error) {
            return Optional.empty();
        }
        return invitations.decide(token, callback.getFrom().getId(), accept);
    }
}
