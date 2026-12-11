package thor.bridge_tournament.presentation.telegram;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Autowired;
import org.telegram.telegrambots.meta.api.methods.commands.SetMyCommands;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.commands.BotCommand;
import org.telegram.telegrambots.meta.api.objects.commands.scope.BotCommandScope;
import org.telegram.telegrambots.meta.api.objects.commands.scope.BotCommandScopeChat;
import org.telegram.telegrambots.meta.api.objects.commands.scope.BotCommandScopeChatMember;
import org.telegram.telegrambots.meta.api.objects.commands.scope.BotCommandScopeDefault;
import org.telegram.telegrambots.meta.api.objects.message.MaybeInaccessibleMessage;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.exceptions.TelegramApiRequestException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.domain.identity.LinkedExternalAccount;
import thor.bridge_tournament.core.port.dto.UserTournamentContextDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentContextDto;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.presentation.telegram.handler.CommandHandler;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

@Slf4j
@Component
@RequiredArgsConstructor(onConstructor_ = @Autowired)
public class TelegramCommandMenu {
    private static final List<TelegramCommand> ADMIN_COMMANDS = List.of(TelegramCommand.REGISTER_USER, TelegramCommand.LINK_TG, TelegramCommand.ADD_MOVEMENT);
    private static final int STARTUP_PAGE_SIZE = 100;
    private static final int STARTUP_REQUEST_INTERVAL_MILLIS = 100;
    private static final int TOO_MANY_REQUESTS = 429;
    private final UserIdentityService identities;
    private final TelegramAdminAccess admins;
    private final Set<ExternalIdentity> adminUsers = ConcurrentHashMap.newKeySet();
    private final Set<MenuTarget> targets = ConcurrentHashMap.newKeySet();
    private final Map<MenuTarget, MenuState> menus = new ConcurrentHashMap<>();
    private Map<TelegramCommand, String> descriptions = Map.of();

    public TelegramCommandMenu(UserIdentityService identities) {
        this(identities, new TelegramAdminAccess(List.of()));
    }

    public void initialize(TelegramClient client, List<CommandHandler> handlers) {
        descriptions = handlers.stream().collect(Collectors.toMap(CommandHandler::getCommand,
                handler -> TournamentMessages.shorten(handler.getDescription(), 35),
                (first, second) -> first));
        try {
            client.execute(SetMyCommands.builder().commands(commands(commandNames(UserTournamentContextDto.unregistered())))
                    .scope(new BotCommandScopeDefault()).build());
        } catch (TelegramApiException e) {
            throw new RuntimeException(e);
        }
    }

    public void refresh(Update update, TelegramClient client) {
        MaybeInaccessibleMessage message = update.hasCallbackQuery() ? update.getCallbackQuery().getMessage() : update.getMessage();
        String type = message.getChat().getType();
        if (!Set.of("private", "group", "supergroup").contains(type)) {
            return;
        }
        var target = new MenuTarget(message.getChatId(), TelegramUtils.getUser(update).getId(), type.equals("private"));
        if (admins.isAdmin(update)) adminUsers.add(target.identity());
        else adminUsers.remove(target.identity());
        targets.add(target);
        refresh(List.of(target), client);
    }

    public void refreshAll(TelegramClient client) {
        refresh(List.copyOf(targets), client);
    }

    public void refreshAfterAccountChange(long previousTelegramId, long newTelegramId, String username, TelegramClient client) {
        MenuTarget previous = new MenuTarget(previousTelegramId, previousTelegramId, true);
        MenuTarget current = new MenuTarget(newTelegramId, newTelegramId, true);
        if (admins.isAdmin(username)) adminUsers.add(current.identity());
        else adminUsers.remove(current.identity());
        targets.add(current);
        List<MenuTarget> affected = new ArrayList<>(targets.stream()
                .filter(target -> target.userId() == previousTelegramId || target.userId() == newTelegramId).toList());
        if (!affected.contains(previous)) affected.add(previous);
        refresh(affected, client);
    }

    public void refreshRegisteredUsers(TelegramClient client) {
        String afterExternalId = "";
        try {
            while (!Thread.currentThread().isInterrupted()) {
                List<LinkedExternalAccount> accounts =
                        identities.listLinkedAccounts(IdentityProvider.TELEGRAM, afterExternalId, STARTUP_PAGE_SIZE);
                if (accounts.isEmpty()) return;
                Map<ExternalIdentity, UserTournamentContextDto> contexts = identities.getTournamentContexts(
                        accounts.stream().map(LinkedExternalAccount::identity).toList());
                for (LinkedExternalAccount account : accounts) {
                    if (Thread.currentThread().isInterrupted()) return;
                    UserTournamentContextDto context = contexts.get(account.identity());
                    if (context == null || context.userId() == null) continue;
                    long userId;
                    try {
                        userId = Long.parseLong(account.identity().externalId());
                    } catch (NumberFormatException ignored) {
                        continue;
                    }
                    if (userId > 0) {
                        refreshAtStartup(new MenuTarget(userId, userId, true), context, admins.isAdmin(account.username()), client);
                        TimeUnit.MILLISECONDS.sleep(STARTUP_REQUEST_INTERVAL_MILLIS);
                    }
                }
                if (accounts.size() < STARTUP_PAGE_SIZE) return;
                afterExternalId = accounts.getLast().identity().externalId();
            }
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException error) {
            log.warn("Не удалось обновить личные меню при запуске бота", error);
        }
    }

    private void refreshAtStartup(MenuTarget target, UserTournamentContextDto context, boolean admin, TelegramClient client)
            throws InterruptedException {
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                applyMenu(target, context, admin, true, client);
                return;
            } catch (TelegramApiException error) {
                if (error instanceof TelegramApiRequestException response
                        && Integer.valueOf(TOO_MANY_REQUESTS).equals(response.getErrorCode())) {
                    Integer retryAfter = response.getParameters() == null ? null : response.getParameters().getRetryAfter();
                    TimeUnit.SECONDS.sleep(retryAfter == null ? 1 : Math.max(1, retryAfter));
                    if (attempt == 0) continue;
                }
                log.warn("Не удалось обновить меню команд для чата {} и пользователя {}", target.chatId(), target.userId(), error);
                return;
            }
        }
    }

    private void refresh(Collection<MenuTarget> selected, TelegramClient client) {
        if (selected.isEmpty()) {
            return;
        }
        Map<ExternalIdentity, UserTournamentContextDto> contexts;
        try {
            contexts = identities.getTournamentContexts(selected.stream().map(MenuTarget::identity).distinct().toList());
        } catch (RuntimeException e) {
            log.warn("Не удалось загрузить контексты для меню команд", e);
            return;
        }
        for (MenuTarget target : selected) {
            try {
                applyMenu(target, contexts.getOrDefault(target.identity(), UserTournamentContextDto.unregistered()),
                        adminUsers.contains(target.identity()), false, client);
            } catch (TelegramApiException e) {
                log.warn("Не удалось обновить меню команд для чата {} и пользователя {}", target.chatId(), target.userId(), e);
            }
        }
    }

    private void applyMenu(MenuTarget target, UserTournamentContextDto context, boolean admin, boolean startup, TelegramClient client)
            throws TelegramApiException {
        List<TelegramCommand> names = new ArrayList<>(commandNames(context));
        if (admin) names.addAll(ADMIN_COMMANDS);
        MenuState menu = menus.computeIfAbsent(target, ignored -> new MenuState());
        synchronized (menu) {
            if (startup && menu.refreshedInteractively) return;
            if (!names.equals(menu.applied)) {
                BotCommandScope scope = target.privateChat()
                        ? new BotCommandScopeChat(Long.toString(target.chatId()))
                        : new BotCommandScopeChatMember(Long.toString(target.chatId()), target.userId());
                client.execute(SetMyCommands.builder().commands(commands(names)).scope(scope).build());
                menu.applied = names;
            }
            if (!startup) menu.refreshedInteractively = true;
        }
    }

    private List<BotCommand> commands(List<TelegramCommand> names) {
        return names.stream().filter(descriptions::containsKey).map(name -> new BotCommand(name.getName(), descriptions.get(name))).toList();
    }

    public static List<TelegramCommand> commandNames(UserTournamentContextDto context) {
        if (context.userId() == null) {
            return List.of(TelegramCommand.HELP, TelegramCommand.PROFILE, TelegramCommand.BOARDS, TelegramCommand.CURRENT);
        }
        List<TelegramCommand> names = new ArrayList<>();
        for (TournamentMenu menu : TournamentMenu.values()) {
            if (menu != TournamentMenu.ACCOUNT && !menu.actions(context).isEmpty()) names.add(menu.getCommand());
        }
        TournamentContextDto director = context.directorTournament();
        names.addAll(List.of(TelegramCommand.CURRENT, TelegramCommand.PROFILE));
        if (director != null) {
            names.add(TelegramCommand.TOURNAMENT_SETTINGS);
        }
        names.add(TelegramCommand.HELP);
        return List.copyOf(names);
    }

    private record MenuTarget(long chatId, long userId, boolean privateChat) {
        private ExternalIdentity identity() {
            return new ExternalIdentity(IdentityProvider.TELEGRAM, Long.toString(userId));
        }
    }

    private static final class MenuState {
        private List<TelegramCommand> applied = List.of();
        private boolean refreshedInteractively;
    }
}
