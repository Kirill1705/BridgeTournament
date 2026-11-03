package thor.bridge_tournament.presentation.telegram;

import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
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

import java.util.List;
import java.util.ArrayList;
import java.util.Map;
import java.util.Set;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TelegramCommandMenuTests {
    private static final List<String> DIRECTOR = List.of("addtournamententrybytd", "tournamentresults", "tournamentprotocols", "personalresultsbytd",
            "help", "settings", "addtd", "addtournamentpair", "movementcardbytd", "finishtournament", "preliminaryresults",
            "removeplayer", "starttournament", "addpbn");
    private static final List<String> IDLE = List.of("help", "settings", "joinwithoutpartner", "join", "create");
    private static final long PLAYER_ID = 5_000_000_001L;
    private static final long TD_ID = 5_000_000_002L;

    @Test
    void defaultMenuContainsHelpAndRegisterWhileHelpListsAllHandlersByGroup() throws Exception {
        var names = List.of("help", "create", "nextround", "register", "joinwithoutpartner",
                "addtournamententry", "fix", "movementcard", "addentry", "join");
        var handlers = names.stream().map(name -> {
            var handler = mock(CommandHandler.class);
            when(handler.getName()).thenReturn(name);
            when(handler.getDescription()).thenReturn("Описание " + name);
            return handler;
        }).toList();
        var dispatcher = new MainCommandHandler(handlers, mock(UserIdentityService.class));
        try (var clients = mockConstruction(OkHttpTelegramClient.class)) {
            new TelegramBotMainClass("test-token", dispatcher, new ExceptionHandler(), new TelegramCommandMenu(mock(UserIdentityService.class)));
            var menu = ArgumentCaptor.forClass(SetMyCommands.class);
            verify(clients.constructed().getFirst()).execute(menu.capture());
            assertInstanceOf(BotCommandScopeDefault.class, menu.getValue().getScope());
            assertEquals(List.of("help", "register"),
                    menu.getValue().getCommands().stream().map(BotCommand::getCommand).toList());
        }

        var chat = new Chat(100L, "private");
        var message = new Message();
        message.setChat(chat);
        var update = new Update();
        update.setMessage(message);
        var client = mock(TelegramClient.class);
        new HelpCommandHandler(handlers).handle(update, client, UUID.randomUUID());
        var help = ArgumentCaptor.forClass(SendMessage.class);
        verify(client).execute(help.capture());
        assertEquals("""
                Общие команды:
                /help - Описание help
                /register - Описание register
                /fix - Описание fix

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
    void registrationHandlersAcceptNewCommandNames() {
        var tournaments = mock(TournamentService.class);
        var users = mock(UserService.class);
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
    void unregisteredAndRegisteredIdleUsersHaveExactlyTheirRequestedMenus() {
        assertEquals(List.of("help", "register"), TelegramCommandMenu.commandNames(UserTournamentContextDto.unregistered()));
        assertEquals(IDLE, TelegramCommandMenu.commandNames(context(null, null)));
    }

    @ParameterizedTest
    @EnumSource(value = TournamentStatus.class, names = {"CREATED", "STARTED"})
    void activePlayerMenuDependsOnMovement(TournamentStatus status) {
        assertEquals(List.of("addtournamententry", "fix", "help", "settings", "leave"),
                TelegramCommandMenu.commandNames(context(tournament(status, false), null)));
        var moving = new ArrayList<>(List.of("addtournamententry", "fix", "nextround", "movementcard", "help", "settings"));
        if (status == TournamentStatus.CREATED) moving.add("leave");
        assertEquals(moving,
                TelegramCommandMenu.commandNames(context(tournament(status, true), null)));
    }

    @ParameterizedTest
    @CsvSource({"PRELIMINARY_RESULTS, true", "PRELIMINARY_RESULTS, false", "FINISHED, true", "FINISHED, false"})
    void publishedPlayerResultsAreCombinedWithIdleCommands(TournamentStatus status, boolean movement) {
        var expected = new ArrayList<>(List.of("tournamentresults", "tournamentprotocols", "help", "settings", "joinwithoutpartner", "join", "create"));
        if (status == TournamentStatus.PRELIMINARY_RESULTS) {
            expected.add(2, "personalresults");
            expected.addFirst("fix");
            expected.addFirst("addtournamententry");
            if (!movement) expected.add("leave");
        }
        assertEquals(expected, TelegramCommandMenu.commandNames(context(tournament(status, movement), null)));
    }

    @ParameterizedTest
    @EnumSource(value = TournamentStatus.class, names = {"CREATED", "STARTED", "PRELIMINARY_RESULTS"})
    void activeDirectorHasExactlyTheRequestedCommandsInEveryOpenState(TournamentStatus status) {
        assertEquals(DIRECTOR, TelegramCommandMenu.commandNames(context(null, tournament(status, false))));
    }

    @ParameterizedTest
    @EnumSource(TournamentStatus.class)
    void finishedPlayerCanJoinOrCreateAnotherTournamentRegardlessOfDirectorStatus(TournamentStatus directorStatus) {
        var names = TelegramCommandMenu.commandNames(context(tournament(TournamentStatus.FINISHED, true), tournament(directorStatus, false)));
        assertTrue(names.containsAll(IDLE));
        assertTrue(names.containsAll(List.of("tournamentresults", "tournamentprotocols", "addpbn")));
        assertFalse(names.contains("addtournamententry"));
        assertFalse(names.contains("leave"));
        if (directorStatus != TournamentStatus.FINISHED) {
            assertTrue(names.containsAll(DIRECTOR));
        }
    }

    @ParameterizedTest
    @EnumSource(TournamentStatus.class)
    void removeEntryIsOnlyInAnOpenMovingDirectorsMenu(TournamentStatus status) {
        var commands = TelegramCommandMenu.commandNames(context(null, tournament(status, true)));
        boolean available = status == TournamentStatus.STARTED || status == TournamentStatus.PRELIMINARY_RESULTS;
        assertEquals(available, commands.contains("removeentry"));
        if (available) assertTrue(commands.indexOf("removeentry") < commands.indexOf("addpbn"));
        assertFalse(TelegramCommandMenu.commandNames(context(tournament(status, true), null)).contains("removeentry"));
    }

    @ParameterizedTest
    @EnumSource(value = TournamentStatus.class, names = {"CREATED", "STARTED", "PRELIMINARY_RESULTS"})
    void bothActiveRolesAreCombinedWithoutDuplicatesOrIdleCommands(TournamentStatus directorStatus) {
        var expected = new ArrayList<>(List.of("addtournamententry", "fix", "nextround", "movementcard"));
        expected.addAll(DIRECTOR);
        var names = TelegramCommandMenu.commandNames(context(tournament(TournamentStatus.STARTED, true), tournament(directorStatus, false)));
        assertEquals(expected, names);
        assertEquals(names.size(), Set.copyOf(names).size());
    }

    @Test
    void finishedDirectorRoleDoesNotHideAnActivePlayerRoleAndItsResults() {
        assertEquals(List.of("addtournamententry", "fix", "tournamentresults", "tournamentprotocols", "personalresultsbytd", "help", "settings", "leave", "addpbn"),
                TelegramCommandMenu.commandNames(context(tournament(TournamentStatus.STARTED, false), tournament(TournamentStatus.FINISHED, false))));
        var expected = new ArrayList<>(DIRECTOR);
        expected.add(expected.indexOf("personalresultsbytd"), "personalresults");
        expected.addFirst("fix");
        expected.addFirst("addtournamententry");
        assertEquals(expected, TelegramCommandMenu.commandNames(context(tournament(TournamentStatus.PRELIMINARY_RESULTS, true),
                tournament(TournamentStatus.STARTED, false))));
    }

    @Test
    void menusAreScopedToPrivateChatsAndIndividualGroupMembersAndUnchangedMenusAreNotSentAgain() throws Exception {
        var identities = mock(UserIdentityService.class);
        when(identities.getTournamentContexts(any())).thenReturn(Map.of(identity(PLAYER_ID), context(tournament(TournamentStatus.STARTED, true), null)));
        var menus = new TelegramCommandMenu(identities);
        var client = mock(TelegramClient.class);
        menus.initialize(client, handlers());
        var privateUpdate = update("/help", PLAYER_ID, 100L, "private");
        menus.refresh(privateUpdate, client);
        menus.refresh(privateUpdate, client);
        menus.refresh(update("/help", PLAYER_ID, -100L, "group"), client);
        menus.refresh(update("/help", TD_ID, -100L, "group"), client);

        var requests = org.mockito.ArgumentCaptor.forClass(SetMyCommands.class);
        verify(client, times(4)).execute(requests.capture());
        assertInstanceOf(BotCommandScopeDefault.class, requests.getAllValues().get(0).getScope());
        var privateScope = assertInstanceOf(BotCommandScopeChat.class, requests.getAllValues().get(1).getScope());
        assertEquals("100", privateScope.getChatId());
        var playerScope = assertInstanceOf(BotCommandScopeChatMember.class, requests.getAllValues().get(2).getScope());
        assertEquals("-100", playerScope.getChatId());
        assertEquals(PLAYER_ID, playerScope.getUserId());
        var otherScope = assertInstanceOf(BotCommandScopeChatMember.class, requests.getAllValues().get(3).getScope());
        assertEquals(TD_ID, otherScope.getUserId());
        assertEquals(List.of("help", "register"), names(requests.getAllValues().get(3)));
        verify(identities, never()).resolve(any(), any());
        verify(identities, never()).register(any(), any());
    }

    @Test
    void completingRegistrationRefreshesTheMenuWithoutCreatingAPreliminaryProfile() throws Exception {
        var identities = mock(UserIdentityService.class);
        var registered = new AtomicBoolean();
        var registeredContext = context(null, null);
        when(identities.getTournamentContexts(any())).thenAnswer(call -> registered.get() ? Map.of(identity(PLAYER_ID), registeredContext) : Map.of());
        when(identities.register(any(), any())).thenAnswer(call -> {
            registered.set(true);
            return registeredContext.userId();
        });
        var dispatcher = new MainCommandHandler(handlers(new RegisterCommandHandler(identities)), identities);
        try (var clients = mockConstruction(OkHttpTelegramClient.class)) {
            var bot = new TelegramBotMainClass("test-token", dispatcher, new ExceptionHandler(), new TelegramCommandMenu(identities));
            bot.consume(update("/register", PLAYER_ID, 100L, "private"));
            bot.consume(update("Анна", PLAYER_ID, 100L, "private"));
            bot.consume(update("Иванова", PLAYER_ID, 100L, "private"));
            verify(identities, never()).register(any(), any());
            bot.consume(update("2.5", PLAYER_ID, 100L, "private"));

            var requests = ArgumentCaptor.forClass(SetMyCommands.class);
            verify(clients.constructed().getFirst(), times(3)).execute(requests.capture());
            assertEquals(List.of("help", "register"), names(requests.getAllValues().get(1)));
            assertEquals(IDLE, names(requests.getAllValues().getLast()));
            verify(identities, times(1)).register(any(), any());
            verify(identities, never()).resolve(any(), any());
        }
    }

    @Test
    void publishingResultsRefreshesOtherKnownPlayersWithOneBulkRead() throws Exception {
        var identities = mock(UserIdentityService.class);
        var tournaments = mock(TournamentService.class);
        var published = new AtomicBoolean();
        UUID directorId = UUID.randomUUID();
        when(identities.resolve(identity(TD_ID), null)).thenReturn(Optional.of(directorId));
        when(identities.getTournamentContexts(any())).thenAnswer(call -> {
            var status = published.get() ? TournamentStatus.PRELIMINARY_RESULTS : TournamentStatus.STARTED;
            return Map.of(identity(PLAYER_ID), context(tournament(status, true), null), identity(TD_ID), context(null, tournament(status, true)));
        });
        doAnswer(call -> { published.set(true); return null; }).when(tournaments).setPreliminaryResultsStatus(directorId);
        var dispatcher = new MainCommandHandler(handlers(new SetPreliminaryResultsStatusHandler(tournaments)), identities);
        try (var clients = mockConstruction(OkHttpTelegramClient.class)) {
            var bot = new TelegramBotMainClass("test-token", dispatcher, new ExceptionHandler(), new TelegramCommandMenu(identities));
            bot.consume(update("/help", PLAYER_ID, 100L, "private"));
            bot.consume(update("/preliminaryresults", TD_ID, 101L, "private"));

            var requests = ArgumentCaptor.forClass(SetMyCommands.class);
            verify(clients.constructed().getFirst(), times(4)).execute(requests.capture());
            var last = requests.getAllValues().getLast();
            assertEquals("100", assertInstanceOf(BotCommandScopeChat.class, last.getScope()).getChatId());
            assertEquals(List.of("addtournamententry", "fix", "tournamentresults", "tournamentprotocols", "help", "settings", "joinwithoutpartner", "join", "create"), names(last));
            verify(identities, times(1)).getTournamentContexts(argThat(requested -> requested.size() == 2));
        }
    }

    @Test
    void callbackMenuBelongsToClickingGroupMemberRatherThanTheBotThatSentTheMessage() throws Exception {
        var identities = mock(UserIdentityService.class);
        when(identities.getTournamentContexts(any())).thenReturn(Map.of(identity(PLAYER_ID), context(tournament(TournamentStatus.STARTED, false), null)));
        var menus = new TelegramCommandMenu(identities);
        var client = mock(TelegramClient.class);
        menus.initialize(client, handlers());
        var botMessage = update("Кнопки", 999L, -100L, "supergroup").getMessage();
        var callback = new CallbackQuery();
        callback.setFrom(new User(PLAYER_ID, "Игрок", false));
        callback.setMessage(botMessage);
        var update = new Update();
        update.setCallbackQuery(callback);
        menus.refresh(update, client);

        var requests = ArgumentCaptor.forClass(SetMyCommands.class);
        verify(client, times(2)).execute(requests.capture());
        var scope = assertInstanceOf(BotCommandScopeChatMember.class, requests.getValue().getScope());
        assertEquals(PLAYER_ID, scope.getUserId());
        assertEquals(List.of("addtournamententry", "fix", "help", "settings", "leave"), names(requests.getValue()));
        verify(identities).getTournamentContexts(List.of(identity(PLAYER_ID)));
    }

    @Test
    void failedDeliveryIsRetriedAndContextReadFailureDoesNotBreakTheUpdate() throws Exception {
        var identities = mock(UserIdentityService.class);
        when(identities.getTournamentContexts(any())).thenReturn(Map.of());
        var menus = new TelegramCommandMenu(identities);
        var client = mock(TelegramClient.class);
        menus.initialize(client, handlers());
        when(client.execute(any(SetMyCommands.class))).thenThrow(new TelegramApiException("Temporary error")).thenReturn(true);
        var update = update("/help", PLAYER_ID, 100L, "private");
        assertDoesNotThrow(() -> menus.refresh(update, client));
        assertDoesNotThrow(() -> menus.refresh(update, client));
        menus.refresh(update, client);
        verify(client, times(3)).execute(any(SetMyCommands.class));

        when(identities.getTournamentContexts(any())).thenThrow(new IllegalStateException("Temporary database error"));
        assertDoesNotThrow(() -> menus.refresh(update, client));
        verify(client, times(3)).execute(any(SetMyCommands.class));
    }

    private List<String> names(SetMyCommands request) {
        return request.getCommands().stream().map(BotCommand::getCommand).toList();
    }

    private List<CommandHandler> handlers(CommandHandler... replacements) throws Exception {
        var names = new ArrayList<>(DIRECTOR);
        names.addAll(List.of("register", "joinwithoutpartner", "join", "create", "addtournamententry", "fix", "nextround", "movementcard", "leave"));
        var handlers = new ArrayList<CommandHandler>();
        for (String name : names) {
            var replacement = java.util.Arrays.stream(replacements).filter(handler -> handler.getName().equals(name)).findFirst();
            if (replacement.isPresent()) {
                handlers.add(replacement.get());
            } else {
                var handler = mock(CommandHandler.class);
                when(handler.getName()).thenReturn(name);
                when(handler.getDescription()).thenReturn("Описание " + name);
                when(handler.canHandle(name)).thenReturn(true);
                when(handler.handle(any(), any(), any())).thenReturn(Optional.empty());
                handlers.add(handler);
            }
        }
        return handlers;
    }

    private Update update(String text, long userId, long chatId, String type) {
        var update = TournamentCommandsTests.message(text);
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
