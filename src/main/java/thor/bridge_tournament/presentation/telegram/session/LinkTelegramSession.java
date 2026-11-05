package thor.bridge_tournament.presentation.telegram.session;

import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.core.port.input.UserService;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;
import thor.bridge_tournament.presentation.telegram.session.state.SessionState;
import thor.bridge_tournament.presentation.telegram.session.state.tournament.UserSelectionButtons;

import java.util.List;

public class LinkTelegramSession extends AbstractSessionWithState<LinkTelegramSession.LinkData> {
    private final UserIdentityService identities;
    private boolean applied;

    public LinkTelegramSession(Update update, TelegramClient client, UserService users, UserIdentityService identities) {
        super(new SelectProfileState(users), update, client, new LinkData());
        this.identities = identities;
    }

    @Override
    protected void finishInteractiveChain(long chatId, TelegramClient client) throws TelegramApiException {
        LinkTelegramSession.LinkData data = getData();
        if (data.isCancelled()) {
            TournamentMessages.send(client, chatId, "Действие отменено.");
            return;
        }
        if (!applied) {
            identities.linkByUsername(data.getUser().id(), IdentityProvider.TELEGRAM, data.getUsername());
            applied = true;
        }
        TournamentMessages.send(client, chatId, "Привязка @" + data.getUsername() + " к игроку "
                + TournamentMessages.user(data.getUser()) + " сохранена. При обращении к боту этот аккаунт получит существующий профиль игрока.");
    }

    @Data
    public static class LinkData {
        private UserDto user;
        private String username;
        private boolean cancelled;
    }

    @RequiredArgsConstructor
    private static class SelectProfileState implements SessionState<LinkData> {
        private final UserService users;
        private final UserSelectionButtons buttons = new UserSelectionButtons();
        private List<UserDto> matches = List.of();

        @Override
        public void sendInfo(TelegramClient client, long chatId, LinkData data) throws TelegramApiException {
            if (matches.isEmpty()) {
                TournamentMessages.send(client, chatId, "Введите фамилию игрока для привязки Telegram. Отмена: /cancel.");
            } else {
                buttons.sendInfo(client, chatId, "Выберите игрока из найденных по фамилии или введите другую фамилию.", matches);
            }
        }

        @Override
        public boolean handle(Update update, TelegramClient client, SessionWithState<LinkData> session) throws TelegramApiException {
            if (update.hasCallbackQuery()) {
                UserSelectionButtons.Selection selected = buttons.handle(update, client, matches);
                if (selected.cancelled()) {
                    session.getData().setCancelled(true);
                    return true;
                }
                if (selected.user() != null) {
                    session.getData().setUser(selected.user());
                    session.updateState(new UsernameState());
                }
            } else if (update.hasMessage() && update.getMessage().hasText()) {
                matches = TournamentMessages.sortedUsers(users.findBySurname(update.getMessage().getText().strip()));
                if (matches.isEmpty()) {
                    TournamentMessages.send(client, TelegramUtils.getChatId(update), "Игроки с такой фамилией не найдены. Можно создать профиль командой /registeruser.");
                }
            }
            return false;
        }
    }

    private static class UsernameState implements SessionState<LinkData> {
        @Override
        public void sendInfo(TelegramClient client, long chatId, LinkData data) throws TelegramApiException {
            TournamentMessages.send(client, chatId, "Введите Telegram username для игрока "
                    + TournamentMessages.user(data.getUser()) + ", с @ или без него. Отмена: /cancel.");
        }

        @Override
        public boolean handle(Update update, TelegramClient client, SessionWithState<LinkData> session) throws TelegramApiException {
            if (update.hasCallbackQuery()) {
                client.execute(AnswerCallbackQuery.builder().callbackQueryId(update.getCallbackQuery().getId()).build());
                return false;
            }
            if (!update.hasMessage() || !update.getMessage().hasText()) return false;
            String username = update.getMessage().getText().strip().replaceFirst("^@", "");
            if (!username.matches("[A-Za-z0-9_]{1,32}")) {
                TournamentMessages.send(client, TelegramUtils.getChatId(update), "Некорректный username. Введите только латинские буквы, цифры и подчёркивание, без пробелов.");
                return false;
            }
            session.getData().setUsername(username);
            return true;
        }
    }
}
