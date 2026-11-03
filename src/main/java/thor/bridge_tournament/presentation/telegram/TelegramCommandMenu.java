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
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.port.dto.UserTournamentContextDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentContextDto;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.presentation.telegram.handler.CommandHandler;

import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

@Slf4j
@Component
@RequiredArgsConstructor(onConstructor_ = @Autowired)
public class TelegramCommandMenu {
    private static final List<String> ADMIN_COMMANDS = List.of("registeruser", "linktg");
    private static final List<String> COMMAND_ORDER = List.of("addtournamententry", "fix", "nextround", "movementcard",
            "addtournamententrybytd", "tournamentresults", "tournamentprotocols", "personalresults", "personalresultsbytd", "help", "settings");
    private static final List<String> DIRECTOR_COMMANDS = List.of("addtd", "addtournamententrybytd", "addtournamentpair",
            "movementcardbytd", "finishtournament", "preliminaryresults", "removeplayer", "starttournament",
            "tournamentprotocols", "tournamentresults");
    private final UserIdentityService identities;
    private final TelegramAdminAccess admins;
    private final Set<ExternalIdentity> adminUsers = ConcurrentHashMap.newKeySet();
    private final Set<MenuTarget> targets = ConcurrentHashMap.newKeySet();
    private final Map<MenuTarget, List<String>> applied = new ConcurrentHashMap<>();
    private Map<String, String> descriptions = Map.of();

    public TelegramCommandMenu(UserIdentityService identities) {
        this(identities, new TelegramAdminAccess(List.of()));
    }

    public void initialize(TelegramClient client, List<CommandHandler> handlers) {
        descriptions = handlers.stream().collect(Collectors.toMap(CommandHandler::getName,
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
        var message = update.hasCallbackQuery() ? update.getCallbackQuery().getMessage() : update.getMessage();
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
        for (var target : selected) {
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

    private List<BotCommand> commands(List<String> names) {
        return names.stream().filter(descriptions::containsKey).map(name -> new BotCommand(name, descriptions.get(name))).toList();
    }

    static List<String> commandNames(UserTournamentContextDto context) {
        var names = new LinkedHashSet<String>();
        names.add("help");
        if (context.userId() == null) {
            names.add("register");
            return List.copyOf(names);
        }
        names.add("settings");
        var player = context.playerTournament();
        var director = context.directorTournament();
        boolean playing = player != null && (player.status() == TournamentStatus.CREATED || player.status() == TournamentStatus.STARTED);
        boolean directing = director != null && director.status() != TournamentStatus.FINISHED;
        if (!playing && !directing || player != null && player.status() == TournamentStatus.FINISHED) {
            names.addAll(List.of("joinwithoutpartner", "join", "create"));
        }
        if (playing || player != null && player.status() == TournamentStatus.PRELIMINARY_RESULTS) {
            names.add("addtournamententry");
            names.add("fix");
            if (playing && player.withMovement()) {
                names.addAll(List.of("nextround", "movementcard"));
            }
        }
        if (player != null && (player.status() == TournamentStatus.CREATED || !player.withMovement()
                && (player.status() == TournamentStatus.STARTED || player.status() == TournamentStatus.PRELIMINARY_RESULTS))) {
            names.add("leave");
        }
        if (directing) {
            names.addAll(DIRECTOR_COMMANDS);
        }
        if (resultsAvailable(player) || resultsAvailable(director)) {
            names.addAll(List.of("tournamentprotocols", "tournamentresults"));
        }
        if (player != null && player.status() == TournamentStatus.PRELIMINARY_RESULTS) names.add("personalresults");
        if (director != null) names.add("personalresultsbytd");
        if (director != null && director.withMovement()
                && (director.status() == TournamentStatus.STARTED || director.status() == TournamentStatus.PRELIMINARY_RESULTS)) {
            names.add("removeentry");
        }
        if (director != null) names.add("addpbn");
        return names.stream().sorted(Comparator.comparingInt(name -> {
            int index = COMMAND_ORDER.indexOf(name);
            return index < 0 ? COMMAND_ORDER.size() : index;
        })).toList();
    }

    private static boolean resultsAvailable(TournamentContextDto tournament) {
        return tournament != null && (tournament.status() == TournamentStatus.PRELIMINARY_RESULTS
                || tournament.status() == TournamentStatus.FINISHED);
    }

    private record MenuTarget(long chatId, long userId, boolean privateChat) {
        private ExternalIdentity identity() {
            return new ExternalIdentity(IdentityProvider.TELEGRAM, Long.toString(userId));
        }
    }
}
