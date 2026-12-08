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
    private static final List<TelegramCommand> ADMIN_COMMANDS = List.of(TelegramCommand.REGISTER_USER, TelegramCommand.LINK_TG);
    private static final List<TelegramCommand> COMMAND_ORDER = List.of(TelegramCommand.ADD_TOURNAMENT_ENTRY, TelegramCommand.ADD_ENTRY_OUTSIDE, TelegramCommand.FIX, TelegramCommand.VIEW_BOARD, TelegramCommand.HAND,
            TelegramCommand.HAND_ID, TelegramCommand.CLEAR_DEAL, TelegramCommand.MINIMAX, TelegramCommand.NEXT_ROUND, TelegramCommand.MOVEMENT_CARD,
            TelegramCommand.ADD_TOURNAMENT_ENTRY_BY_TD, TelegramCommand.TOURNAMENT_RESULTS, TelegramCommand.HELP,
            TelegramCommand.SETTINGS, TelegramCommand.TOURNAMENT_SETTINGS, TelegramCommand.TEAM_RESULTS,
            TelegramCommand.ADD_TEAM, TelegramCommand.LEAVE_TEAM, TelegramCommand.ADD_TEAM_BY_TD, TelegramCommand.REMOVE_TEAM_BY_TD);
    private static final List<TelegramCommand> DIRECTOR_COMMANDS = List.of(TelegramCommand.ADD_TD, TelegramCommand.ADD_TOURNAMENT_ENTRY_BY_TD, TelegramCommand.ADD_TOURNAMENT_PAIR,
            TelegramCommand.MOVEMENT_CARD_BY_TD, TelegramCommand.FINISH_TOURNAMENT, TelegramCommand.PRELIMINARY_RESULTS, TelegramCommand.REMOVE_PLAYER, TelegramCommand.START_TOURNAMENT,
            TelegramCommand.TOURNAMENT_RESULTS);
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
        var names = new LinkedHashSet<TelegramCommand>();
        names.add(TelegramCommand.HELP);
        if (context.userId() == null) {
            names.add(TelegramCommand.REGISTER);
            names.add(TelegramCommand.VIEW_BOARD);
            return List.copyOf(names);
        }
        names.add(TelegramCommand.SETTINGS);
        names.add(TelegramCommand.VIEW_BOARD);
        names.add(TelegramCommand.HAND);
        names.add(TelegramCommand.HAND_ID);
        names.add(TelegramCommand.CLEAR_DEAL);
        names.add(TelegramCommand.MINIMAX);
        TournamentContextDto player = context.playerTournament();
        TournamentContextDto director = context.directorTournament();
        boolean playing = player != null && (player.status() == TournamentStatus.CREATED || player.status() == TournamentStatus.STARTED);
        boolean directing = director != null && director.status() != TournamentStatus.FINISHED;
        if (!playing && !directing || player != null && player.status() == TournamentStatus.FINISHED) {
            names.addAll(List.of(TelegramCommand.JOIN_WITHOUT_PARTNER, TelegramCommand.JOIN, TelegramCommand.CREATE));
        }
        if (playing || player != null && player.status() == TournamentStatus.PRELIMINARY_RESULTS) {
            names.add(TelegramCommand.ADD_TOURNAMENT_ENTRY);
            if (player.withMovement() && player.status() != TournamentStatus.CREATED) names.add(TelegramCommand.ADD_ENTRY_OUTSIDE);
            names.add(TelegramCommand.FIX);
            if (playing && player.withMovement()) {
                names.addAll(List.of(TelegramCommand.NEXT_ROUND, TelegramCommand.MOVEMENT_CARD));
            }
        }
        if (player != null && (player.status() == TournamentStatus.CREATED || !player.withMovement()
                && (player.status() == TournamentStatus.STARTED || player.status() == TournamentStatus.PRELIMINARY_RESULTS))) {
            names.add(TelegramCommand.LEAVE);
        }
        if (directing) {
            names.addAll(DIRECTOR_COMMANDS);
        } else if (director != null) {
            names.add(TelegramCommand.ADD_TOURNAMENT_ENTRY_BY_TD);
        }
        if (resultsAvailable(player) || resultsAvailable(director)) {
            names.add(TelegramCommand.TOURNAMENT_RESULTS);
        }
        if (director != null && director.withMovement()
                && (director.status() == TournamentStatus.STARTED || director.status() == TournamentStatus.PRELIMINARY_RESULTS)) {
            names.add(TelegramCommand.REMOVE_ENTRY);
        }
        if (director != null && director.withMovement() && director.status() == TournamentStatus.STARTED) {
            names.add(TelegramCommand.CANCEL_TOURNAMENT_START);
        }
        if (director != null) names.addAll(List.of(TelegramCommand.ADD_PBN, TelegramCommand.TOURNAMENT_SETTINGS));
        if (player != null && player.supportsTeams()) {
            if (player.canChangeTeams() && player.hasPair() && player.status() != TournamentStatus.FINISHED) {
                names.addAll(List.of(TelegramCommand.ADD_TEAM, TelegramCommand.LEAVE_TEAM));
            }
            if (resultsAvailable(player)) {
                names.add(TelegramCommand.TEAM_RESULTS);
            }
        }
        if (director != null && director.supportsTeams()) {
            names.add(TelegramCommand.TEAM_RESULTS);
            if (director.canChangeTeams()) {
                names.add(TelegramCommand.ADD_TEAM_BY_TD);
                if (directing) names.add(TelegramCommand.REMOVE_TEAM_BY_TD);
            }
        }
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
