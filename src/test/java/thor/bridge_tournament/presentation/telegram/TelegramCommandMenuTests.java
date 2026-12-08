package thor.bridge_tournament.presentation.telegram;

import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedConstruction;
import org.telegram.telegrambots.client.okhttp.OkHttpTelegramClient;
import org.telegram.telegrambots.meta.api.methods.commands.SetMyCommands;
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
import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.port.dto.UserTournamentContextDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentContextDto;
import thor.bridge_tournament.presentation.telegram.exception.ExceptionHandler;
import thor.bridge_tournament.presentation.telegram.handler.*;
import thor.bridge_tournament.presentation.telegram.handler.CommandHandler;

import java.util.List;
import java.util.ArrayList;
import java.util.Map;
import java.util.Set;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

public class TelegramCommandMenuTests {
    private static final List<String> DIRECTOR = List.of("viewboard", "hand", "handid", "cleardeal", "minimax", "addtournamententrybytd", "tournamentresults",
            "help", "settings", "tournamentsettings", "addtd", "addtournamentpair", "movementcardbytd", "finishtournament", "preliminaryresults",
            "removeplayer", "starttournament", "addpbn");
    private static final List<String> IDLE = List.of("viewboard", "hand", "handid", "cleardeal", "minimax", "help", "settings", "joinwithoutpartner", "join", "create");
    private static final long PLAYER_ID = 5_000_000_001L;
    private static final long TD_ID = 5_000_000_002L;

    @Test
    public void defaultMenuContainsHelpAndRegisterWhileHelpListsAllHandlersByGroup() throws Exception {
        List<String> names = List.of("help", "create", "nextround", "register", "joinwithoutpartner",
                "addtournamententry", "fix", "movementcard", "addentry", "join", "viewboard");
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
            assertEquals(List.of("help", "register", "viewboard"),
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
                /register - Описание register
                /fix - Описание fix
                /viewboard - Описание viewboard

                Команды для игроков турнира:
                /nextround - Описание nextround
                /joinwithoutpartner - Описание joinwithoutpartner
                /addtournamententry - Описание addtournamententry
                /movementcard - Описание movementcard
                /join - Описание join

                Команды для судей:
                /create - Описание create

                Команды вне турнира:
                /addentry - Описание addentry
                """, help.getValue().getText());
    }

    @Test
    public void registrationHandlersAcceptNewCommandNames() {
        TournamentService tournaments = mock(TournamentService.class);
        UserService users = mock(UserService.class);
        var pair = new AddTournamentPairHandler(tournaments, users);
        var player = new AddTournamentPlayerHandler(tournaments, users);
        assertTrue(pair.canHandle("join"));
        assertTrue(pair.canHandle("JOIN"));
        assertFalse(pair.canHandle("addpair"));
        assertTrue(player.canHandle("joinwithoutpartner"));
        assertTrue(player.canHandle("JOINWITHOUTPARTNER"));
        assertFalse(player.canHandle("addplayer"));
    }

    @Test
    public void unregisteredAndRegisteredIdleUsersHaveExactlyTheirRequestedMenus() {
        assertEquals(List.of("help", "register", "viewboard"), commandNames(UserTournamentContextDto.unregistered()));
        assertEquals(IDLE, commandNames(context(null, null)));
    }

    @ParameterizedTest
    @EnumSource(TournamentStatus.class)
    public void handIdAndClearDealAreAdjacentWhileOtherSpecializedCommandsRemainHidden(TournamentStatus status) {
        List<String> names = commandNames(context(tournament(status, true), tournament(status, false)));
        int handIndex = names.indexOf(TelegramCommand.HAND.getName());
        assertEquals(List.of("hand", "handid", "cleardeal"), names.subList(handIndex, handIndex + 3));
        assertFalse(names.contains(TelegramCommand.MINIMAX_ID.getName()));
        assertFalse(names.contains(TelegramCommand.RESTORE_HAND.getName()));
    }

    @ParameterizedTest
    @EnumSource(value = TournamentStatus.class, names = {"CREATED", "STARTED"})
    public void activePlayerMenuDependsOnMovement(TournamentStatus status) {
        assertEquals(List.of("addtournamententry", "fix", "viewboard", "hand", "handid", "cleardeal", "minimax", "help", "settings", "leave"),
                commandNames(context(tournament(status, false), null)));
        var moving = new ArrayList<>(List.of("addtournamententry", "fix", "viewboard", "hand", "handid", "cleardeal", "minimax", "nextround", "movementcard", "help", "settings"));
        if (status == TournamentStatus.CREATED) moving.add("leave");
        if (status == TournamentStatus.STARTED) moving.add(1, "addentryoutside");
        assertEquals(moving,
                commandNames(context(tournament(status, true), null)));
    }

    @ParameterizedTest
    @CsvSource({"PRELIMINARY_RESULTS, true", "PRELIMINARY_RESULTS, false", "FINISHED, true", "FINISHED, false"})
    public void publishedPlayerResultsAreCombinedWithIdleCommands(TournamentStatus status, boolean movement) {
        var expected = new ArrayList<>(List.of("viewboard", "hand", "handid", "cleardeal", "minimax", "tournamentresults", "help", "settings", "joinwithoutpartner", "join", "create"));
        if (status == TournamentStatus.PRELIMINARY_RESULTS) {
            expected.addFirst("fix");
            expected.addFirst("addtournamententry");
            if (movement) expected.add(1, "addentryoutside");
            if (!movement) expected.add("leave");
        }
        assertEquals(expected, commandNames(context(tournament(status, movement), null)));
    }

    @ParameterizedTest
    @EnumSource(value = TournamentStatus.class, names = {"CREATED", "STARTED", "PRELIMINARY_RESULTS"})
    public void activeDirectorHasExactlyTheRequestedCommandsInEveryOpenState(TournamentStatus status) {
        List<String> expected = new ArrayList<>(DIRECTOR);
        if (status != TournamentStatus.CREATED) expected.add(expected.indexOf("addpbn"), "removeentry");
        assertEquals(expected, commandNames(context(null, tournament(status, false))));
    }

    @Test
    public void teamCommandsRespectTournamentModeRoleAndFinishedException() {
        TournamentContextDto active = new TournamentContextDto(UUID.randomUUID(), TournamentStatus.STARTED, false, true, true);
        TournamentContextDto finished = new TournamentContextDto(UUID.randomUUID(), TournamentStatus.FINISHED, false, true, true);
        TournamentContextDto moving = new TournamentContextDto(UUID.randomUUID(), TournamentStatus.FINISHED, true, true, true);
        TournamentContextDto unpaired = new TournamentContextDto(UUID.randomUUID(), TournamentStatus.STARTED, false, true, false);
        assertEquals(List.of("addteam", "leaveteam"), teamCommands(active, null));
        assertEquals(List.of("teamresults", "addteambytd", "removeteambytd"), teamCommands(null, active));
        assertEquals(List.of("teamresults"), teamCommands(finished, null));
        assertEquals(List.of("teamresults", "addteambytd"), teamCommands(null, finished));
        assertTrue(teamCommands(moving, moving).isEmpty());
        assertTrue(teamCommands(unpaired, null).isEmpty());
        assertTrue(teamCommands(tournament(TournamentStatus.FINISHED, false), null).isEmpty());
    }

    private List<String> teamCommands(TournamentContextDto player, TournamentContextDto director) {
        return TelegramCommandMenu.commandNames(context(player, director)).stream()
                .filter(TelegramCommand::isTeamCommand).map(TelegramCommand::getName).toList();
    }

    @Test
    public void handAndMinimaxStayAvailableForInternalIdInputWithoutAnEditableCurrentTournament() {
        TournamentContextDto finished = tournament(TournamentStatus.FINISHED, false);
        assertTrue(commandNames(context(null, finished)).contains("hand"));
        assertTrue(commandNames(context(finished, tournament(TournamentStatus.STARTED, false))).containsAll(List.of("viewboard", "hand", "handid", "cleardeal", "minimax")));
        assertTrue(commandNames(context(finished, finished)).contains("hand"));
        assertTrue(commandNames(context(finished, null)).containsAll(List.of("viewboard", "hand", "handid", "cleardeal", "minimax")));
    }

    @ParameterizedTest
    @EnumSource(TournamentStatus.class)
    public void finishedPlayerCanJoinOrCreateAnotherTournamentRegardlessOfDirectorStatus(TournamentStatus directorStatus) {
        List<String> names = commandNames(context(tournament(TournamentStatus.FINISHED, true), tournament(directorStatus, false)));
        assertTrue(names.containsAll(IDLE));
        assertTrue(names.containsAll(List.of("tournamentresults", "tournamentsettings", "addpbn")));
        assertFalse(names.contains("addtournamententry"));
        assertFalse(names.contains("leave"));
        if (directorStatus != TournamentStatus.FINISHED) {
            assertTrue(names.containsAll(DIRECTOR.stream().filter(name -> !Set.of("viewboard", "hand", "handid", "cleardeal", "minimax").contains(name)).toList()));
        }
    }

    @ParameterizedTest
    @EnumSource(TournamentStatus.class)
    public void removeEntryIsOnlyInAnOpenDirectorsMenu(TournamentStatus status) {
        List<String> commands = commandNames(context(null, tournament(status, true)));
        boolean available = status == TournamentStatus.STARTED || status == TournamentStatus.PRELIMINARY_RESULTS;
        assertEquals(available, commands.contains("removeentry"));
        assertEquals(available, commandNames(context(null, tournament(status, false))).contains("removeentry"));
        assertTrue(commands.contains("addtournamententrybytd"));
        if (available) assertTrue(commands.indexOf("removeentry") < commands.indexOf("addpbn"));
        assertFalse(commandNames(context(tournament(status, true), null)).contains("removeentry"));
    }

    @ParameterizedTest
    @EnumSource(value = TournamentStatus.class, names = {"CREATED", "STARTED", "PRELIMINARY_RESULTS"})
    public void bothActiveRolesAreCombinedWithoutDuplicatesOrIdleCommands(TournamentStatus directorStatus) {
        var expected = new ArrayList<>(List.of("addtournamententry", "addentryoutside", "fix", "viewboard", "hand", "handid", "cleardeal", "minimax", "nextround", "movementcard"));
        expected.addAll(DIRECTOR.stream().filter(name -> !Set.of("viewboard", "hand", "handid", "cleardeal", "minimax").contains(name)).toList());
        List<String> names = commandNames(context(tournament(TournamentStatus.STARTED, true), tournament(directorStatus, false)));
        if (directorStatus != TournamentStatus.CREATED) expected.add(expected.indexOf("addpbn"), "removeentry");
        assertEquals(expected, names);
        assertEquals(names.size(), Set.copyOf(names).size());
    }

    @Test
    public void finishedDirectorRoleDoesNotHideAnActivePlayerRoleAndItsResults() {
        assertEquals(List.of("addtournamententry", "fix", "viewboard", "hand", "handid", "cleardeal", "minimax", "addtournamententrybytd", "tournamentresults", "help", "settings", "tournamentsettings", "leave", "addpbn"),
                commandNames(context(tournament(TournamentStatus.STARTED, false), tournament(TournamentStatus.FINISHED, false))));
        var expected = new ArrayList<>(DIRECTOR);
        expected.addFirst("fix");
        expected.addFirst("addtournamententry");
        expected.add(1, "addentryoutside");
        expected.add(expected.indexOf("addpbn"), "removeentry");
        assertEquals(expected, commandNames(context(tournament(TournamentStatus.PRELIMINARY_RESULTS, true),
                tournament(TournamentStatus.STARTED, false))));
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
        assertEquals(List.of("help", "register", "viewboard"), names(requests.getAllValues().get(3)));
        verify(identities, never()).resolve(any(), any());
        verify(identities, never()).register(any(), any());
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
        var dispatcher = new MainCommandHandler(handlers(new RegisterCommandHandler(identities)), identities);
        try (MockedConstruction<OkHttpTelegramClient> clients = mockConstruction(OkHttpTelegramClient.class)) {
            var bot = new TelegramBotMainClass("test-token", dispatcher, new ExceptionHandler(), new TelegramCommandMenu(identities));
            bot.consume(update("/register", PLAYER_ID, 100L, "private"));
            bot.consume(update("Анна", PLAYER_ID, 100L, "private"));
            bot.consume(update("Иванова", PLAYER_ID, 100L, "private"));
            verify(identities, never()).register(any(), any());
            bot.consume(update("2.5", PLAYER_ID, 100L, "private"));

            ArgumentCaptor<SetMyCommands> requests = ArgumentCaptor.forClass(SetMyCommands.class);
            verify(clients.constructed().getFirst(), times(3)).execute(requests.capture());
            assertEquals(List.of("help", "register", "viewboard"), names(requests.getAllValues().get(1)));
            assertEquals(IDLE, names(requests.getAllValues().getLast()));
            verify(identities, times(1)).register(any(), any());
            verify(identities, never()).resolve(any(), any());
        }
    }

    @Test
    public void publishingResultsRefreshesOtherKnownPlayersWithOneBulkRead() throws Exception {
        UserIdentityService identities = mock(UserIdentityService.class);
        TournamentService tournaments = mock(TournamentService.class);
        var published = new AtomicBoolean();
        UUID directorId = UUID.randomUUID();
        when(identities.resolve(identity(TD_ID), null)).thenReturn(Optional.of(directorId));
        when(identities.getTournamentContexts(any())).thenAnswer(call -> {
            TournamentStatus status = published.get() ? TournamentStatus.PRELIMINARY_RESULTS : TournamentStatus.STARTED;
            return Map.of(identity(PLAYER_ID), context(tournament(status, true), null), identity(TD_ID), context(null, tournament(status, true)));
        });
        doAnswer(call -> { published.set(true); return null; }).when(tournaments).setPreliminaryResultsStatus(directorId);
        MainCommandHandler dispatcher = new MainCommandHandler(handlers(
                new SetPreliminaryResultsStatusHandler(tournaments), new CancelTournamentStartHandler(tournaments)), identities);
        try (MockedConstruction<OkHttpTelegramClient> clients = mockConstruction(OkHttpTelegramClient.class)) {
            var bot = new TelegramBotMainClass("test-token", dispatcher, new ExceptionHandler(), new TelegramCommandMenu(identities));
            bot.consume(update("/help", PLAYER_ID, 100L, "private"));
            bot.consume(update("/preliminaryresults", TD_ID, 101L, "private"));

            ArgumentCaptor<SetMyCommands> requests = ArgumentCaptor.forClass(SetMyCommands.class);
            verify(clients.constructed().getFirst(), times(5)).execute(requests.capture());
            List<SetMyCommands> playerMenus = requests.getAllValues().stream()
                    .filter(request -> request.getScope() instanceof BotCommandScopeChat chat && chat.getChatId().equals("100"))
                    .toList();
            SetMyCommands last = playerMenus.getLast();
            List<SetMyCommands> directorMenus = requests.getAllValues().stream()
                    .filter(request -> request.getScope() instanceof BotCommandScopeChat chat && chat.getChatId().equals("101"))
                    .toList();
            String cancelStart = TelegramCommand.CANCEL_TOURNAMENT_START.getName();
            assertTrue(names(directorMenus.getFirst()).contains(cancelStart));
            assertFalse(names(directorMenus.getLast()).contains(cancelStart));
            assertEquals(List.of("addtournamententry", "fix", "viewboard", "hand", "handid", "cleardeal", "minimax", "tournamentresults", "help", "settings", "joinwithoutpartner", "join", "create"), names(last));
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
        assertEquals(List.of("addtournamententry", "fix", "viewboard", "hand", "handid", "cleardeal", "minimax", "help", "settings", "leave"), names(requests.getValue()));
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
        names.add(TelegramCommand.CANCEL_TOURNAMENT_START.getName());
        names.addAll(List.of("register", "joinwithoutpartner", "join", "create", "addtournamententry", "fix", "nextround", "movementcard", "leave"));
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
