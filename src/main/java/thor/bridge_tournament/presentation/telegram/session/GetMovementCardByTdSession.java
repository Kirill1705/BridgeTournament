package thor.bridge_tournament.presentation.telegram.session;

import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.port.input.MovementService;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.input.UserService;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;

import java.util.UUID;

public class GetMovementCardByTdSession implements UserSession {
    private final MovementService movements;
    private final TournamentService tournaments;
    private final UserService users;
    private final UUID tdId;
    private final long telegramUserId;
    private final long chatId;
    private boolean completed;

    public GetMovementCardByTdSession(MovementService movements, TournamentService tournaments, UserService users,
                                      UUID tdId, Update update) {
        this.movements = movements;
        this.tournaments = tournaments;
        this.users = users;
        this.tdId = tdId;
        this.telegramUserId = TelegramUtils.getUser(update).getId();
        this.chatId = TelegramUtils.getChatId(update);
    }

    @Override
    public boolean handleMessage(Update update, TelegramClient client) {
        if (TelegramUtils.getUser(update).getId() != telegramUserId || TelegramUtils.getChatId(update) != chatId) {
            return false;
        }
        if (completed) {
            return true;
        }
        try {
            if (update.hasCallbackQuery()) {
                client.execute(AnswerCallbackQuery.builder().callbackQueryId(update.getCallbackQuery().getId()).build());
                return false;
            }
            if (!update.hasMessage() || !update.getMessage().hasText()) {
                return false;
            }
            String username = update.getMessage().getText().strip().replaceFirst("^@+", "");
            var matches = users.findByUsername(IdentityProvider.TELEGRAM, username);
            if (matches.size() != 1) {
                TournamentMessages.send(client, chatId, matches.isEmpty()
                        ? "Пользователь с таким username не найден. Проверьте написание."
                        : "Не удалось однозначно определить пользователя по username.");
                return false;
            }
            var player = matches.getFirst();
            var participants = tournaments.getAllPlayers(tdId);
            boolean registered = participants.playersWithOutPair().stream().anyMatch(user -> user.id().equals(player.id()))
                    || participants.pairs().stream().anyMatch(pair -> pair.firstPlayer().id().equals(player.id())
                    || pair.secondPlayer().id().equals(player.id()));
            if (!registered) {
                TournamentMessages.send(client, chatId, "Этот игрок не участвует в вашем текущем турнире. Укажите другого игрока.");
                return false;
            }
            var card = movements.getMovementCardByTd(tdId, player.id());
            TournamentMessages.movementCardByTd(client, chatId, player, card);
            completed = true;
            return true;
        } catch (TelegramApiException e) {
            throw new RuntimeException(e);
        }
    }
}
