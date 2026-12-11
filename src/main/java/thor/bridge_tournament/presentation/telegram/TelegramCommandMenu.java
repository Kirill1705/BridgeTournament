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
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.port.dto.UserTournamentContextDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentContextDto;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.presentation.telegram.handler.CommandHandler;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

@Slf4j
@Component
@RequiredArgsConstructor(onConstructor_ = @Autowired)
public class TelegramCommandMenu {
    private static final List<TelegramCommand> ADMIN_COMMANDS = List.of(TelegramCommand.REGISTER_USER, TelegramCommand.LINK_TG, TelegramCommand.ADD_MOVEMENT);
    private final UserIdentityService identities;
    private final TelegramAdminAccess admins;
    private final Set<ExternalIdentity> adminUsers = ConcurrentHashMap.newKeySet();
    private final Set<MenuTarget> targets = ConcurrentHashMap.newKeySet();
    private final Map<MenuTarget, List<TelegramCommand>> applied = new ConcurrentHashMap<>();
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
        for (TelegramCommandMenu.MenuTarget target : selected) {
            var names = new java.util.ArrayList<>(commandNames(contexts.getOrDefault(target.identity(), UserTournamentContextDto.unregistered())));
            if (adminUsers.contains(target.identity())) names.addAll(ADMIN_COMMANDS);
            if (names.equals(applied.get(target))) {
                continue;
            }
            BotCommandScope scope = target.privateChat()
                    ? new BotCommandScopeChat(Long.toString(target.chatId()))
                    : new BotCommandScopeChatMember(Long.toString(target.chatId()), target.userId());
            try {
                client.execute(SetMyCommands.builder().commands(commands(names)).scope(scope).build());
                applied.put(target, names);
            } catch (TelegramApiException e) {
                log.warn("Не удалось обновить меню команд для чата {} и пользователя {}", target.chatId(), target.userId(), e);
            }
        }
    }

    private List<BotCommand> commands(List<TelegramCommand> names) {
        return names.stream().filter(descriptions::containsKey).map(name -> new BotCommand(name.getName(), descriptions.get(name))).toList();
    }

    public static List<TelegramCommand> commandNames(UserTournamentContextDto context) {
        if (context.userId() == null) {
            return List.of(TelegramCommand.HELP, TelegramCommand.REGISTER, TelegramCommand.BOARDS, TelegramCommand.CURRENT);
        }
        List<TelegramCommand> names = new java.util.ArrayList<>();
        for (TournamentMenu menu : TournamentMenu.values()) {
            if (!menu.actions(context).isEmpty()) names.add(menu.getCommand());
        }
        TournamentContextDto director = context.directorTournament();
        names.addAll(List.of(TelegramCommand.CURRENT, TelegramCommand.SETTINGS));
        if (director != null) {
            names.addAll(List.of(TelegramCommand.TOURNAMENT_SETTINGS, TelegramCommand.ADD_PBN));
        }
        names.add(TelegramCommand.HELP);
        return List.copyOf(names);
    }

    private record MenuTarget(long chatId, long userId, boolean privateChat) {
        private ExternalIdentity identity() {
            return new ExternalIdentity(IdentityProvider.TELEGRAM, Long.toString(userId));
        }
    }
}
