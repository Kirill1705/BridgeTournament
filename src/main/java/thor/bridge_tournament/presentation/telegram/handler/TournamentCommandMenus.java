package thor.bridge_tournament.presentation.telegram.handler;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.domain.settings.SettingKey;
import thor.bridge_tournament.core.port.dto.UserTournamentContextDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentContextDto;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.core.port.input.UserSettingsService;
import thor.bridge_tournament.presentation.telegram.BoardLookupMode;
import thor.bridge_tournament.presentation.telegram.HandPhotos;
import thor.bridge_tournament.presentation.telegram.TelegramCommand;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMenu;
import thor.bridge_tournament.presentation.telegram.TelegramCommandLog;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;
import thor.bridge_tournament.presentation.telegram.session.CommandMenuSession;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Configuration(proxyBeanMethods = false)
public class TournamentCommandMenus {
    private static final String CALLBACK_PREFIX = "tm:";
    private static final String ACTION_SEPARATOR = ":menu:";
    private final ObjectProvider<CommandHandler> handlers;
    private final UserIdentityService identities;
    private final UserSettingsService settings;

    public TournamentCommandMenus(ObjectProvider<CommandHandler> handlers, UserIdentityService identities, UserSettingsService settings) {
        this.handlers = handlers;
        this.identities = identities;
        this.settings = settings;
    }

    @Bean
    public CommandHandler movementMenu() {
        return new MenuHandler(TournamentMenu.PLAYER_MOVEMENT);
    }

    @Bean
    public CommandHandler boardsMenu() {
        return new MenuHandler(TournamentMenu.DEALS);
    }

    @Bean
    public CommandHandler participationMenu() {
        return new MenuHandler(TournamentMenu.REGISTRATION);
    }

    @Bean
    public CommandHandler tournamentMenu() {
        return new MenuHandler(TournamentMenu.DIRECTOR);
    }

    @Bean
    public CommandHandler teamsMenu() {
        return new MenuHandler(TournamentMenu.PLAYER_TEAMS);
    }

    @Bean
    public CommandHandler tournamentResultsMenu() {
        return new MenuHandler(TournamentMenu.REPORTS);
    }

    @Bean
    public CommandHandler profileMenu() {
        return new MenuHandler(TournamentMenu.ACCOUNT);
    }

    private UserTournamentContextDto context(ExternalIdentity identity) {
        return identities.getTournamentContexts(List.of(identity))
                .getOrDefault(identity, UserTournamentContextDto.unregistered());
    }

    private static UUID tournamentId(TournamentContextDto tournament) {
        return tournament == null ? null : tournament.id();
    }

    public static boolean isMenuCallback(Update update) {
        return update.hasCallbackQuery() && update.getCallbackQuery().getData() != null
                && update.getCallbackQuery().getData().startsWith(CALLBACK_PREFIX);
    }

    public static Optional<TelegramCommand> callbackCommand(Update update) {
        if (!isMenuCallback(update)) return Optional.empty();
        String data = update.getCallbackQuery().getData();
        int separator = data.indexOf(ACTION_SEPARATOR);
        return separator < 0 ? Optional.empty() : TelegramCommand.fromName(data.substring(separator + ACTION_SEPARATOR.length()));
    }

    public record MenuAction(TelegramCommand command, String actionName, UUID userId, CommandMenuSession.Action action) {
    }

    private record MenuKey(long chatId, long telegramId, UserTournamentContextDto context, BoardLookupMode mode,
                           List<String> actions, String photoFileId) {
    }

    private record SavedMenu(String prefix, MenuKey key, List<CommandMenuSession.Choice> choices) {
    }

    public final class MenuHandler implements CommandHandler {
        private final TournamentMenu menu;
        private final Map<MenuKey, SavedMenu> menus = new ConcurrentHashMap<>();
        private final Map<String, SavedMenu> menusByPrefix = new ConcurrentHashMap<>();

        private MenuHandler(TournamentMenu menu) {
            this.menu = menu;
        }

        @Override
        public TelegramCommand getCommand() {
            return menu.getCommand();
        }

        @Override
        public String getDescription() {
            return menu.getDescription();
        }

        @Override
        public Optional<UserSession> handle(Update update, TelegramClient client, UUID userId) throws TelegramApiException {
            ExternalIdentity identity = new ExternalIdentity(IdentityProvider.TELEGRAM, TelegramUtils.getUser(update).getId().toString());
            UserTournamentContextDto opened = context(identity);
            if (menu != TournamentMenu.DEALS) return openActions(menu, update, client, userId, identity, opened, null);
            if (userId == null || opened.playerTournament() == null && opened.directorTournament() == null) {
                return openActions(menu, update, client, userId, identity, opened, BoardLookupMode.INTERNAL_ID);
            }
            if (!Boolean.TRUE.equals(settings.getSetting(userId, SettingKey.ASK_BOARD_LOOKUP_MODE.name()).value())) {
                return openActions(menu, update, client, userId, identity, opened, BoardLookupMode.TOURNAMENT_NUMBER);
            }
            List<CommandMenuSession.Choice> modes = Arrays.stream(BoardLookupMode.values())
                    .map(mode -> new CommandMenuSession.Choice(mode.getCallback(), mode.getLabel(),
                            activeClient -> {
                                UserTournamentContextDto current = context(identity);
                                if (!sameTournamentContext(opened, current, userId)) {
                                    return unavailable(update, activeClient);
                                }
                                return openActions(menu, update, activeClient, userId, identity, current, mode);
                            })).toList();
            CommandMenuSession session = menuSession(update, opened, null, modes);
            session.send(client, "Как найти сдачу?", false);
            return Optional.of(session);
        }

        private Optional<UserSession> openActions(TournamentMenu section, Update update, TelegramClient client, UUID userId,
                ExternalIdentity identity, UserTournamentContextDto opened, BoardLookupMode mode) throws TelegramApiException {
            Map<TelegramCommand, CommandHandler> byCommand = new EnumMap<>(TelegramCommand.class);
            handlers.stream().forEach(handler -> byCommand.put(handler.getCommand(), handler));
            List<CommandMenuSession.Choice> choices = actions(section, opened, mode).stream()
                    .flatMap(command -> choice(command, byCommand.get(command), section, update, userId, identity, opened, mode).stream())
                    .toList();
            if (choices.isEmpty()) {
                TournamentMessages.send(client, TelegramUtils.getChatId(update), "Для этого меню сейчас нет доступных действий.");
                return Optional.empty();
            }
            CommandMenuSession session = menuSession(update, opened, mode, choices);
            session.send(client, mode == null ? section.getDescription() : "Сдачи " + (mode == BoardLookupMode.INTERNAL_ID ? "по ID" : "по номеру"), false);
            return Optional.of(session);
        }

        private Optional<CommandMenuSession.Choice> choice(TelegramCommand command, CommandHandler handler, TournamentMenu section,
                Update update, UUID userId, ExternalIdentity identity, UserTournamentContextDto opened, BoardLookupMode mode) {
            TournamentMenu child = TournamentMenu.nestedSection(command).orElse(null);
            if (child == null && handler == null) return Optional.empty();
            String label = child == null ? handler.getDescription() : child.getDescription();
            return Optional.of(new CommandMenuSession.Choice(command.getName(), label, activeClient -> {
                UserTournamentContextDto current = context(identity);
                boolean sameContext = menu == TournamentMenu.ACCOUNT ? Objects.equals(userId, current.userId())
                        : sameTournamentContext(opened, current, userId);
                if (!sameContext || !actions(section, current, mode).contains(command)) {
                    TelegramCommandLog.write(update, userId, command.getName(), "unavailable", null);
                    return unavailable(update, activeClient);
                }
                if (child != null) return openActions(child, update, activeClient, userId, identity, current, null);
                if (mode != null && handler instanceof BoardLookupHandler boardHandler) {
                    return boardHandler.handle(update, activeClient, userId, mode);
                }
                return handler.handle(update, activeClient, userId);
            }));
        }

        private List<TelegramCommand> actions(TournamentMenu section, UserTournamentContextDto context, BoardLookupMode mode) {
            return mode == null ? section.actions(context) : TournamentMenu.boardActions(context, mode);
        }

        private CommandMenuSession menuSession(Update update, UserTournamentContextDto opened, BoardLookupMode mode,
                                               List<CommandMenuSession.Choice> choices) {
            MenuKey key = new MenuKey(TelegramUtils.getChatId(update), TelegramUtils.getUser(update).getId(), opened, mode,
                    choices.stream().map(CommandMenuSession.Choice::key).toList(), HandPhotos.fileId(update).orElse(null));
            SavedMenu saved = menus.computeIfAbsent(key, unused -> {
                String prefix = CALLBACK_PREFIX + UUID.randomUUID().toString().substring(0, 18) + ACTION_SEPARATOR;
                SavedMenu created = new SavedMenu(prefix, key, choices);
                menusByPrefix.put(prefix, created);
                return created;
            });
            return new CommandMenuSession(update, choices, saved.prefix());
        }

        public Optional<MenuAction> findMenuAction(Update update) {
            String data = update.getCallbackQuery().getData();
            int separator = data.indexOf(ACTION_SEPARATOR);
            if (separator < 0) return Optional.empty();
            int actionStart = separator + ACTION_SEPARATOR.length();
            SavedMenu saved = menusByPrefix.get(data.substring(0, actionStart));
            if (saved == null || saved.key().chatId() != TelegramUtils.getChatId(update)
                    || saved.key().telegramId() != TelegramUtils.getUser(update).getId()) return Optional.empty();
            String action = data.substring(actionStart);
            return saved.choices().stream().filter(choice -> choice.key().equals(action)).findFirst()
                    .map(choice -> new MenuAction(menu.getCommand(), action, saved.key().context().userId(), choice.action()));
        }
    }

    private static boolean sameTournamentContext(UserTournamentContextDto opened, UserTournamentContextDto current, UUID userId) {
        return Objects.equals(userId, current.userId())
                && Objects.equals(tournamentId(opened.directorTournament()), tournamentId(current.directorTournament()))
                && Objects.equals(tournamentId(opened.playerTournament()), tournamentId(current.playerTournament()));
    }

    private static Optional<UserSession> unavailable(Update update, TelegramClient client) throws TelegramApiException {
        TournamentMessages.send(client, TelegramUtils.getChatId(update),
                "Текущий турнир или доступные действия изменились. Откройте меню заново.");
        return Optional.empty();
    }
}
