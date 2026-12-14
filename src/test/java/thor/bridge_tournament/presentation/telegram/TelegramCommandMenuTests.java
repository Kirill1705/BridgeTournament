package thor.bridge_tournament.presentation.telegram;

import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedConstruction;
import org.springframework.context.ApplicationEventPublisher;
import org.telegram.telegrambots.client.okhttp.OkHttpTelegramClient;
import org.telegram.telegrambots.meta.api.methods.commands.SetMyCommands;
import org.telegram.telegrambots.meta.api.methods.send.SendDocument;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.chat.Chat;
import org.telegram.telegrambots.meta.api.objects.commands.BotCommand;
import org.telegram.telegrambots.meta.api.objects.commands.scope.BotCommandScopeDefault;
import org.telegram.telegrambots.meta.api.objects.commands.scope.BotCommandScopeChat;
import org.telegram.telegrambots.meta.api.objects.commands.scope.BotCommandScopeChatMember;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.core.port.input.UserService;
import thor.bridge_tournament.core.port.input.UserSettingsService;
import thor.bridge_tournament.core.service.TelegramAccountChangeService;
import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.domain.identity.LinkedExternalAccount;
import thor.bridge_tournament.core.domain.player.ProfileField;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.UserTournamentContextDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentContextDto;
import thor.bridge_tournament.presentation.telegram.exception.ExceptionHandler;
import thor.bridge_tournament.presentation.telegram.handler.*;
import thor.bridge_tournament.presentation.telegram.handler.CommandHandler;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.ArrayList;
import java.util.Map;
import java.util.Set;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.dispatcherForMenu;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.menuAction;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.callback;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.selectionButton;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.selectionButtons;
import static org.mockito.Mockito.*;

public class TelegramCommandMenuTests {
    private static final List<String> DIRECTOR = List.of("boards", "participation", "tournament", "tournamentresults", "current", "profile", "help");
    private static final List<String> IDLE = List.of("boards", "participation", "tournament", "current", "profile", "help");
    private static final long PLAYER_ID = 5_000_000_001L;
    private static final long TD_ID = 5_000_000_002L;

    @Test
    public void defaultMenuContainsHelpAndProfileWhileHelpListsAllHandlersByGroup() throws Exception {
        List<String> names = List.of("help", "boards", "participation", "tournament", "current", "create", "nextround", "profile", "register", "joinwithoutpartner",
                "addtournamententry", "fix", "movementcard", "addboard", "addentry", "join", "viewboard");
        List<CommandHandler> handlers = names.stream().map(name -> {
            CommandHandler handler = mock(CommandHandler.class);
            when(handler.getName()).thenReturn(name);
            when(handler.getCommand()).thenReturn(TelegramCommand.fromName(name).orElseThrow());
            when(handler.getDescription()).thenReturn("Описание " + name);
            return handler;
        }).toList();
        var dispatcher = new MainCommandHandler(handlers, mock(UserIdentityService.class));
        try (MockedConstruction<OkHttpTelegramClient> clients = mockConstruction(OkHttpTelegramClient.class)) {
            new TelegramBotMainClass("test-token", dispatcher, new ExceptionHandler(), new TelegramCommandMenu(mock(UserIdentityService.class)));
            ArgumentCaptor<SetMyCommands> menu = ArgumentCaptor.forClass(SetMyCommands.class);
            verify(clients.constructed().getFirst()).execute(menu.capture());
            assertInstanceOf(BotCommandScopeDefault.class, menu.getValue().getScope());
            assertEquals(List.of("help", "profile", "boards", "current"),
                    menu.getValue().getCommands().stream().map(BotCommand::getCommand).toList());
        }

        var chat = new Chat(100L, "private");
        var message = new Message();
        message.setChat(chat);
        var update = new Update();
        update.setMessage(message);
        TelegramClient client = mock(TelegramClient.class);
        new HelpCommandHandler(handlers).handle(update, client, UUID.randomUUID());
        ArgumentCaptor<SendMessage> help = ArgumentCaptor.forClass(SendMessage.class);
        verify(client).execute(help.capture());
        assertEquals("""
                Общие команды:
                /help - Описание help
                /boards - Описание boards
                /participation - Описание participation
                /current - Описание current
                /profile - Описание profile

                Команды для судей:
                /tournament - Описание tournament

                Команды вне турнира:
                /addboard - Описание addboard
                """, help.getValue().getText());
    }

    @Test
    public void registrationActionsOnlyRunFromTheMenu() {
        TournamentService tournaments = mock(TournamentService.class);
        UserService users = mock(UserService.class);
        var pair = new AddTournamentPairHandler(tournaments, users);
        var player = new AddTournamentPlayerHandler(tournaments, users);
        assertFalse(pair.canHandle("join"));
        assertFalse(pair.canHandle("JOIN"));
        assertFalse(pair.canHandle("addpair"));
        assertFalse(player.canHandle("joinwithoutpartner"));
        assertFalse(player.canHandle("JOINWITHOUTPARTNER"));
        assertFalse(player.canHandle("addplayer"));
    }

    @Test
    public void unregisteredAndRegisteredIdleUsersHaveExactlyTheirRequestedMenus() {
        assertEquals(List.of("help", "profile", "boards", "current"), commandNames(UserTournamentContextDto.unregistered()));
        assertEquals(IDLE, commandNames(context(null, null)));
    }

    @Test
    public void registeredUserCanEditProfileFromTheCommonMenu() throws Exception {
        UserIdentityService identities = mock(UserIdentityService.class);
        UserTournamentContextDto context = context(null, null);
        UUID userId = context.userId();
        ExternalIdentity telegram = identity(PLAYER_ID);
        when(identities.resolve(telegram, null)).thenReturn(Optional.of(userId));
        when(identities.getTournamentContexts(List.of(telegram))).thenReturn(Map.of(telegram, context));
        when(identities.getProfile(userId, telegram)).thenReturn(new UserDto(userId, null, "Анна", "Иванова", 2d));
        when(identities.updateProfile(userId, telegram, ProfileField.SURNAME, "Петрова"))
                .thenReturn(new UserDto(userId, null, "Анна", "Петрова", 2d));
        MainCommandHandler dispatcher = dispatcherForMenu(identities, TournamentCommandMenus::profileMenu,
                new RegisterCommandHandler(identities), new SettingsCommandHandler(mock(UserSettingsService.class)),
                new EditProfileCommandHandler(identities), new ChangeTelegramCommandHandler(
                        mock(TelegramAccountChangeService.class), mock(ApplicationEventPublisher.class)));
        TelegramClient client = mock(TelegramClient.class);
        TelegramBotMainClass bot = new TelegramBotMainClass("test-token", dispatcher, new ExceptionHandler(),
                mock(TelegramCommandMenu.class), client);

        bot.consume(update("/profile", PLAYER_ID, 100L, "private"));
        assertEquals(List.of("Мои настройки", "Мои данные", "Сменить Telegram", "Движения"),
                selectionButtons(client).stream().map(button -> button.getText()).toList());
        bot.consume(menuAction(client, "editprofile"));
        bot.consume(callback(selectionButton(client, ":SURNAME")));
        bot.consume(callback(selectionButton(client, ":change")));
        bot.consume(update("Петрова", PLAYER_ID, 100L, "private"));

        verify(identities).updateProfile(userId, telegram, ProfileField.SURNAME, "Петрова");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void profileMenuSendsTheAgentGuideAsATextFile(boolean registered) throws Exception {
        UserIdentityService identities = mock(UserIdentityService.class);
        UserTournamentContextDto context = registered ? context(null, null) : UserTournamentContextDto.unregistered();
        ExternalIdentity telegram = identity(PLAYER_ID);
        when(identities.resolve(telegram, null)).thenReturn(Optional.ofNullable(context.userId()));
        when(identities.getTournamentContexts(List.of(telegram))).thenReturn(Map.of(telegram, context));
        MainCommandHandler dispatcher = dispatcherForMenu(identities, TournamentCommandMenus::profileMenu, new McpAgentGuideHandler());
        TelegramClient client = mock(TelegramClient.class);
        TelegramBotMainClass bot = new TelegramBotMainClass("test-token", dispatcher, new ExceptionHandler(),
                mock(TelegramCommandMenu.class), client);
        when(client.execute(any(SendDocument.class))).thenAnswer(call -> {
            SendDocument sent = call.getArgument(0);
            assertEquals("100", sent.getChatId());
            assertEquals("bridge-mcp-telegram-quickstart.txt", sent.getDocument().getMediaName());
            String guide = new String(sent.getDocument().getNewMediaStream().readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(guide.contains("\"scope\":\"bridge:read bridge:write\""));
            assertTrue(guide.contains("/auth/telegram/start"));
            assertTrue(guide.contains("modelcontextprotocol.io"));
            return null;
        });

        bot.consume(update("/profile", PLAYER_ID, 100L, "private"));
        bot.consume(menuAction(client, "mcpagentguide"));

        verify(client).execute(any(SendDocument.class));
    }

    @ParameterizedTest
    @EnumSource(TournamentStatus.class)
    public void boardToolsAppearInsideTheBoardMenu(TournamentStatus status) {
        TournamentContextDto tournament = tournament(status, true);
        UserTournamentContextDto context = context(tournament, tournament);
        List<String> names = commandNames(context);
        assertTrue(names.contains("boards"));
        assertTrue(Set.of("hand", "handid", "restorehand", "cleardeal", "minimax", "minimaxid", "viewboard", "addentry", "addpbn")
                .stream().noneMatch(names::contains));
        assertTrue(TournamentMenu.DEALS.actions(context).containsAll(List.of(TelegramCommand.HAND, TelegramCommand.RESTORE_HAND,
                TelegramCommand.CLEAR_DEAL, TelegramCommand.MINIMAX, TelegramCommand.VIEW_BOARD)));
        assertFalse(TournamentMenu.DEALS.actions(context).contains(TelegramCommand.ADD_PBN));
        assertEquals(status == TournamentStatus.FINISHED ? List.of(TelegramCommand.ADD_TOURNAMENT_BOARD, TelegramCommand.ADD_PBN)
                        : List.of(TelegramCommand.ADD_TOURNAMENT_BOARD, TelegramCommand.ADD_PBN, TelegramCommand.CLEAR_TOURNAMENT_DEALS),
                TournamentMenu.DIRECTOR_DEALS.actions(context));
        assertTrue(TournamentMenu.DIRECTOR_DEALS.actions(context(tournament, null)).isEmpty());
    }

    @ParameterizedTest
    @EnumSource(value = TournamentStatus.class, names = {"CREATED", "STARTED"})
    public void activePlayerSeesMovementMenuOnlyWhenScheduled(TournamentStatus status) {
        assertEquals(IDLE, commandNames(context(tournament(status, false), null)));
        List<String> moving = new ArrayList<>(IDLE);
        moving.addFirst("movement");
        assertEquals(moving, commandNames(context(tournament(status, true), null)));
    }

    @ParameterizedTest
    @CsvSource({"PRELIMINARY_RESULTS, true", "PRELIMINARY_RESULTS, false", "FINISHED, true", "FINISHED, false"})
    public void publishedPlayerResultsAreCombinedWithTournamentMenus(TournamentStatus status, boolean movement) {
        List<String> expected = new ArrayList<>(IDLE);
        expected.add(expected.indexOf("current"), "tournamentresults");
        if (movement) expected.addFirst("movement");
        assertEquals(expected, commandNames(context(tournament(status, movement), null)));
    }

    @ParameterizedTest
    @EnumSource(TournamentStatus.class)
    public void directorStatusMenuShowsCreateAndTheApplicableTransition(TournamentStatus status) {
        UserTournamentContextDto context = context(null, tournament(status, false));
        assertEquals(DIRECTOR, commandNames(context));
        List<TelegramCommand> sections = new ArrayList<>(List.of(TelegramCommand.TOURNAMENT_STATUS, TelegramCommand.MOVEMENT_BY_TD,
                TelegramCommand.PLAYERS_BY_TD, TelegramCommand.BOARDS_BY_TD, TelegramCommand.TOURNAMENT_SETTINGS));
        if (status != TournamentStatus.CREATED) sections.add(2, TelegramCommand.ENTRIES_BY_TD);
        assertEquals(sections, TournamentMenu.DIRECTOR.actions(context));
        assertEquals(List.of(TelegramCommand.TOURNAMENT_STATUS), TournamentMenu.DIRECTOR.actions(context(null, null)));
        List<TelegramCommand> actions = TournamentMenu.STATUS.actions(context);
        assertEquals(switch (status) {
            case CREATED -> List.of(TelegramCommand.CREATE, TelegramCommand.START_TOURNAMENT);
            case STARTED -> List.of(TelegramCommand.CREATE, TelegramCommand.PRELIMINARY_RESULTS);
            case PRELIMINARY_RESULTS -> List.of(TelegramCommand.CREATE, TelegramCommand.FINISH_TOURNAMENT);
            case FINISHED -> List.of(TelegramCommand.CREATE);
        }, actions);
        assertTrue(TournamentMenu.PLAYERS.actions(context).contains(TelegramCommand.DETACH_DIRECTOR_TOURNAMENT));
        assertTrue(TournamentMenu.DIRECTOR_MOVEMENT.actions(context).contains(TelegramCommand.VIEW_MOVEMENT_BY_TD));
        assertFalse(TournamentMenu.RESULTS.actions(context).contains(TelegramCommand.VIEW_BOARD));
        assertTrue(TournamentMenu.boardActions(context, BoardLookupMode.TOURNAMENT_NUMBER).contains(TelegramCommand.VIEW_BOARD));
        assertTrue(TournamentMenu.boardActions(context, BoardLookupMode.INTERNAL_ID).contains(TelegramCommand.VIEW_BOARD));
        assertFalse(TournamentMenu.PLAYER_MOVEMENT.actions(context(tournament(status, true), null))
                .contains(TelegramCommand.VIEW_MOVEMENT_BY_TD));
    }

    @Test
    public void teamMenusRespectRoleAndFinishedException() {
        TournamentContextDto active = new TournamentContextDto(UUID.randomUUID(), TournamentStatus.STARTED, false, true, true);
        TournamentContextDto finished = new TournamentContextDto(UUID.randomUUID(), TournamentStatus.FINISHED, true, true, true);
        TournamentContextDto unpaired = new TournamentContextDto(UUID.randomUUID(), TournamentStatus.STARTED, false, true, false);
        assertEquals(List.of(TelegramCommand.ADD_TEAM, TelegramCommand.LEAVE_TEAM), TournamentMenu.PLAYER_TEAMS.actions(context(active, null)));
        assertEquals(List.of(TelegramCommand.ADD_TEAM_BY_TD, TelegramCommand.REMOVE_TEAM_BY_TD),
                TournamentMenu.DIRECTOR_TEAMS.actions(context(null, active)));
        assertTrue(TournamentMenu.PLAYER_TEAMS.actions(context(finished, null)).isEmpty());
        assertEquals(List.of(TelegramCommand.ADD_TEAM_BY_TD), TournamentMenu.DIRECTOR_TEAMS.actions(context(null, finished)));
        assertTrue(TournamentMenu.PLAYER_TEAMS.actions(context(unpaired, null)).isEmpty());
        assertTrue(commandNames(context(active, active)).containsAll(List.of("teams", "tournament")));
        assertFalse(commandNames(context(active, active)).contains("teamsbytd"));
        assertTrue(TournamentMenu.DIRECTOR.actions(context(active, active)).contains(TelegramCommand.TEAMS_BY_TD));

        TournamentContextDto teamMovement = new TournamentContextDto(UUID.randomUUID(), TournamentStatus.PRELIMINARY_RESULTS,
                true, false, true, true);
        assertTrue(TournamentMenu.PLAYER_TEAMS.actions(context(teamMovement, null)).isEmpty());
        assertEquals(List.of(TelegramCommand.ADD_TEAM_BY_TD, TelegramCommand.REMOVE_TEAM_BY_TD),
                TournamentMenu.DIRECTOR_TEAMS.actions(context(null, teamMovement)));
        assertEquals(List.of(TelegramCommand.PAIR_RESULTS), TournamentMenu.REPORTS.actions(context(teamMovement, teamMovement)));
        assertEquals(List.of(TelegramCommand.PAIR_RESULTS, TelegramCommand.TEAM_RESULTS), TournamentMenu.REPORTS.actions(context(finished, null)));
    }

    @ParameterizedTest
    @EnumSource(TournamentStatus.class)
    public void removeEntryIsOnlyInAnOpenDirectorsMenu(TournamentStatus status) {
        boolean available = status == TournamentStatus.STARTED || status == TournamentStatus.PRELIMINARY_RESULTS;
        for (boolean schedule : List.of(false, true)) {
            assertEquals(available, TournamentMenu.RESULTS.actions(context(null, tournament(status, schedule))).contains(TelegramCommand.REMOVE_ENTRY));
        }
        assertFalse(commandNames(context(tournament(status, true), null)).contains("entriesbytd"));
    }

    @ParameterizedTest
    @EnumSource(TournamentStatus.class)
    public void bothRolesShareOneBoardMenuWithoutHidingThePlayersMovement(TournamentStatus status) {
        List<String> expected = new ArrayList<>(DIRECTOR);
        expected.addFirst("movement");
        TournamentContextDto tournament = tournament(status, true);
        List<String> names = commandNames(context(tournament, tournament));
        assertEquals(expected, names);
        assertEquals(names.size(), Set.copyOf(names).size());
    }

    @Test
    public void menusAreScopedToPrivateChatsAndIndividualGroupMembersAndUnchangedMenusAreNotSentAgain() throws Exception {
        UserIdentityService identities = mock(UserIdentityService.class);
        when(identities.getTournamentContexts(any())).thenReturn(Map.of(identity(PLAYER_ID), context(tournament(TournamentStatus.STARTED, true), null)));
        var menus = new TelegramCommandMenu(identities);
        TelegramClient client = mock(TelegramClient.class);
        menus.initialize(client, handlers());
        Update privateUpdate = update("/help", PLAYER_ID, 100L, "private");
        menus.refresh(privateUpdate, client);
        menus.refresh(privateUpdate, client);
        menus.refresh(update("/help", PLAYER_ID, -100L, "group"), client);
        menus.refresh(update("/help", TD_ID, -100L, "group"), client);

        ArgumentCaptor<SetMyCommands> requests = org.mockito.ArgumentCaptor.forClass(SetMyCommands.class);
        verify(client, times(4)).execute(requests.capture());
        assertInstanceOf(BotCommandScopeDefault.class, requests.getAllValues().get(0).getScope());
        BotCommandScopeChat privateScope = assertInstanceOf(BotCommandScopeChat.class, requests.getAllValues().get(1).getScope());
        assertEquals("100", privateScope.getChatId());
        BotCommandScopeChatMember playerScope = assertInstanceOf(BotCommandScopeChatMember.class, requests.getAllValues().get(2).getScope());
        assertEquals("-100", playerScope.getChatId());
        assertEquals(PLAYER_ID, playerScope.getUserId());
        BotCommandScopeChatMember otherScope = assertInstanceOf(BotCommandScopeChatMember.class, requests.getAllValues().get(3).getScope());
        assertEquals(TD_ID, otherScope.getUserId());
        assertEquals(List.of("help", "profile", "boards", "current"), names(requests.getAllValues().get(3)));
        verify(identities, never()).resolve(any(), any());
        verify(identities, never()).register(any(), any());
    }

    @Test
    public void startupRefreshesRegisteredPrivateMenusAndKeepsARecentInteractiveUpdate() throws Exception {
        UserIdentityService identities = mock(UserIdentityService.class);
        long activeId = TD_ID + 1;
        ExternalIdentity player = identity(PLAYER_ID);
        ExternalIdentity director = identity(TD_ID);
        ExternalIdentity active = identity(activeId);
        ExternalIdentity incomplete = identity(activeId + 1);
        when(identities.listLinkedAccounts(IdentityProvider.TELEGRAM, "", 100)).thenReturn(List.of(
                new LinkedExternalAccount(player, null), new LinkedExternalAccount(director, "admin"),
                new LinkedExternalAccount(active, null), new LinkedExternalAccount(incomplete, null)));
        UserTournamentContextDto playerContext = context(tournament(TournamentStatus.STARTED, true), null);
        UserTournamentContextDto directorContext = context(null, tournament(TournamentStatus.STARTED, true));
        when(identities.getTournamentContexts(List.of(player, director, active, incomplete))).thenReturn(
                Map.of(player, playerContext, director, directorContext, active, context(null, null)));
        when(identities.getTournamentContexts(List.of(active))).thenReturn(Map.of(active, directorContext));
        when(identities.getTournamentContexts(List.of(player))).thenReturn(Map.of(player, playerContext));
        TelegramCommandMenu menus = new TelegramCommandMenu(identities, new TelegramAdminAccess(List.of("admin")));
        TelegramClient client = mock(TelegramClient.class);
        List<CommandHandler> configured = new ArrayList<>(handlers());
        CommandHandler registerUser = mock(CommandHandler.class);
        when(registerUser.getCommand()).thenReturn(TelegramCommand.REGISTER_USER);
        when(registerUser.getDescription()).thenReturn("Добавить игрока");
        configured.add(registerUser);
        menus.initialize(client, configured);
        menus.refresh(update("/help", activeId, activeId, "private"), client);

        menus.refreshRegisteredUsers(client);
        menus.refresh(update("/help", PLAYER_ID, PLAYER_ID, "private"), client);

        ArgumentCaptor<SetMyCommands> requests = ArgumentCaptor.forClass(SetMyCommands.class);
        verify(client, times(4)).execute(requests.capture());
        List<SetMyCommands> sent = requests.getAllValues();
        assertInstanceOf(BotCommandScopeDefault.class, sent.get(0).getScope());
        assertEquals(Long.toString(activeId), assertInstanceOf(BotCommandScopeChat.class, sent.get(1).getScope()).getChatId());
        assertEquals(Long.toString(PLAYER_ID), assertInstanceOf(BotCommandScopeChat.class, sent.get(2).getScope()).getChatId());
        assertTrue(names(sent.get(2)).contains(TelegramCommand.MOVEMENT.getName()));
        assertEquals(Long.toString(TD_ID), assertInstanceOf(BotCommandScopeChat.class, sent.get(3).getScope()).getChatId());
        assertTrue(names(sent.get(3)).contains(TelegramCommand.REGISTER_USER.getName()));
    }

    @Test
    public void completingRegistrationRefreshesTheMenuWithoutCreatingAPreliminaryProfile() throws Exception {
        UserIdentityService identities = mock(UserIdentityService.class);
        var registered = new AtomicBoolean();
        UserTournamentContextDto registeredContext = context(null, null);
        when(identities.getTournamentContexts(any())).thenAnswer(call -> registered.get() ? Map.of(identity(PLAYER_ID), registeredContext) : Map.of());
        when(identities.register(any(), any())).thenAnswer(call -> {
            registered.set(true);
            return registeredContext.userId();
        });
        CommandHandler[] commands = handlers(new RegisterCommandHandler(identities)).toArray(CommandHandler[]::new);
        MainCommandHandler dispatcher = dispatcherForMenu(identities, TournamentCommandMenus::profileMenu, commands);
        try (MockedConstruction<OkHttpTelegramClient> clients = mockConstruction(OkHttpTelegramClient.class)) {
            var bot = new TelegramBotMainClass("test-token", dispatcher, new ExceptionHandler(), new TelegramCommandMenu(identities));
            bot.consume(update("/profile", PLAYER_ID, 100L, "private"));
            bot.consume(menuAction(clients.constructed().getFirst(), "register"));
            bot.consume(update("Анна", PLAYER_ID, 100L, "private"));
            bot.consume(update("Иванова", PLAYER_ID, 100L, "private"));
            verify(identities, never()).register(any(), any());
            bot.consume(update("2.5", PLAYER_ID, 100L, "private"));

            ArgumentCaptor<SetMyCommands> requests = ArgumentCaptor.forClass(SetMyCommands.class);
            verify(clients.constructed().getFirst(), times(3)).execute(requests.capture());
            assertEquals(List.of("help", "profile", "boards", "current"), names(requests.getAllValues().get(1)));
            assertEquals(IDLE, names(requests.getAllValues().getLast()));
            verify(identities, times(1)).register(any(), any());
            verify(identities).resolve(identity(PLAYER_ID), null);
        }
    }

    @Test
    public void publishingResultsRefreshesOtherKnownPlayersWithOneBulkRead() throws Exception {
        UserIdentityService identities = mock(UserIdentityService.class);
        TournamentService tournaments = mock(TournamentService.class);
        var published = new AtomicBoolean();
        UUID directorId = UUID.randomUUID();
        when(identities.resolve(identity(TD_ID), null)).thenReturn(Optional.of(directorId));
        UUID tournamentId = UUID.randomUUID();
        UUID playerId = UUID.randomUUID();
        when(identities.getTournamentContexts(any())).thenAnswer(call -> {
            TournamentStatus status = published.get() ? TournamentStatus.PRELIMINARY_RESULTS : TournamentStatus.STARTED;
            TournamentContextDto tournament = new TournamentContextDto(tournamentId, status, true);
            return Map.of(identity(PLAYER_ID), new UserTournamentContextDto(playerId, tournament, null),
                    identity(TD_ID), new UserTournamentContextDto(directorId, null, tournament));
        });
        doAnswer(call -> { published.set(true); return null; }).when(tournaments).setPreliminaryResultsStatus(directorId);
        CommandHandler[] commands = handlers(new SetPreliminaryResultsStatusHandler(tournaments)).toArray(CommandHandler[]::new);
        MainCommandHandler dispatcher = dispatcherForMenu(identities, TournamentCommandMenus::tournamentMenu, commands);
        try (MockedConstruction<OkHttpTelegramClient> clients = mockConstruction(OkHttpTelegramClient.class)) {
            var bot = new TelegramBotMainClass("test-token", dispatcher, new ExceptionHandler(), new TelegramCommandMenu(identities));
            bot.consume(update("/help", PLAYER_ID, 100L, "private"));
            bot.consume(update("/tournament", TD_ID, 101L, "private"));
            for (String action : List.of("tournamentstatus", "preliminaryresults")) {
                Update selected = menuAction(clients.constructed().getFirst(), action);
                selected.getCallbackQuery().setFrom(update("Выбор", TD_ID, 101L, "private").getMessage().getFrom());
                selected.getCallbackQuery().setMessage(update("Меню", TD_ID, 101L, "private").getMessage());
                bot.consume(selected);
            }

            ArgumentCaptor<SetMyCommands> requests = ArgumentCaptor.forClass(SetMyCommands.class);
            verify(clients.constructed().getFirst(), times(4)).execute(requests.capture());
            SetMyCommands last = requests.getValue();
            assertEquals("100", assertInstanceOf(BotCommandScopeChat.class, last.getScope()).getChatId());
            assertEquals(List.of("movement", "boards", "participation", "tournament", "tournamentresults", "current", "profile", "help"), names(last));
            verify(identities, times(1)).getTournamentContexts(argThat(requested -> requested.size() == 2));
        }
    }

    @Test
    public void callbackMenuBelongsToClickingGroupMemberRatherThanTheBotThatSentTheMessage() throws Exception {
        UserIdentityService identities = mock(UserIdentityService.class);
        when(identities.getTournamentContexts(any())).thenReturn(Map.of(identity(PLAYER_ID), context(tournament(TournamentStatus.STARTED, false), null)));
        var menus = new TelegramCommandMenu(identities);
        TelegramClient client = mock(TelegramClient.class);
        menus.initialize(client, handlers());
        Message botMessage = update("Кнопки", 999L, -100L, "supergroup").getMessage();
        var callback = new CallbackQuery();
        callback.setFrom(new User(PLAYER_ID, "Игрок", false));
        callback.setMessage(botMessage);
        var update = new Update();
        update.setCallbackQuery(callback);
        menus.refresh(update, client);

        ArgumentCaptor<SetMyCommands> requests = ArgumentCaptor.forClass(SetMyCommands.class);
        verify(client, times(2)).execute(requests.capture());
        BotCommandScopeChatMember scope = assertInstanceOf(BotCommandScopeChatMember.class, requests.getValue().getScope());
        assertEquals(PLAYER_ID, scope.getUserId());
        assertEquals(IDLE, names(requests.getValue()));
        verify(identities).getTournamentContexts(List.of(identity(PLAYER_ID)));
    }

    @Test
    public void failedDeliveryIsRetriedAndContextReadFailureDoesNotBreakTheUpdate() throws Exception {
        UserIdentityService identities = mock(UserIdentityService.class);
        when(identities.getTournamentContexts(any())).thenReturn(Map.of());
        var menus = new TelegramCommandMenu(identities);
        TelegramClient client = mock(TelegramClient.class);
        menus.initialize(client, handlers());
        when(client.execute(any(SetMyCommands.class))).thenThrow(new TelegramApiException("Temporary error")).thenReturn(true);
        Update update = update("/help", PLAYER_ID, 100L, "private");
        assertDoesNotThrow(() -> menus.refresh(update, client));
        assertDoesNotThrow(() -> menus.refresh(update, client));
        menus.refresh(update, client);
        verify(client, times(3)).execute(any(SetMyCommands.class));

        when(identities.getTournamentContexts(any())).thenThrow(new IllegalStateException("Temporary database error"));
        assertDoesNotThrow(() -> menus.refresh(update, client));
        verify(client, times(3)).execute(any(SetMyCommands.class));
    }

    private List<String> commandNames(UserTournamentContextDto context) {
        return TelegramCommandMenu.commandNames(context).stream().map(TelegramCommand::getName).toList();
    }

    private List<String> names(SetMyCommands request) {
        return request.getCommands().stream().map(BotCommand::getCommand).toList();
    }

    private List<CommandHandler> handlers(CommandHandler... replacements) throws Exception {
        var names = new ArrayList<>(DIRECTOR);
        names.addAll(List.of("register", "viewboard", "movement", "preliminaryresults"));
        var handlers = new ArrayList<CommandHandler>();
        for (String name : names) {
            Optional<CommandHandler> replacement = java.util.Arrays.stream(replacements).filter(handler -> handler.getName().equals(name)).findFirst();
            if (replacement.isPresent()) {
                handlers.add(replacement.get());
            } else {
                CommandHandler handler = mock(CommandHandler.class);
                when(handler.getName()).thenReturn(name);
                when(handler.getCommand()).thenReturn(TelegramCommand.fromName(name).orElseThrow());
                when(handler.getDescription()).thenReturn("Описание " + name);
                when(handler.canHandle(name)).thenReturn(true);
                when(handler.handle(any(), any(), any())).thenReturn(Optional.empty());
                handlers.add(handler);
            }
        }
        return handlers;
    }

    private Update update(String text, long userId, long chatId, String type) {
        Update update = TournamentCommandsTests.message(text);
        update.getMessage().setFrom(new User(userId, "Пользователь", false));
        update.getMessage().setChat(new Chat(chatId, type));
        return update;
    }

    private ExternalIdentity identity(long userId) {
        return new ExternalIdentity(IdentityProvider.TELEGRAM, Long.toString(userId));
    }

    private TournamentContextDto tournament(TournamentStatus status, boolean movement) {
        return new TournamentContextDto(UUID.randomUUID(), status, movement);
    }

    private UserTournamentContextDto context(TournamentContextDto player, TournamentContextDto director) {
        return new UserTournamentContextDto(UUID.randomUUID(), player, director);
    }
}
