package thor.bridge_tournament.presentation.telegram;

import org.junit.jupiter.api.Test;
import org.telegram.telegrambots.client.okhttp.OkHttpTelegramClient;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import org.mockito.MockedConstruction;
import thor.bridge_tournament.core.port.dto.UserTournamentContextDto;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.presentation.telegram.exception.ExceptionHandler;
import thor.bridge_tournament.presentation.telegram.handler.CancelCommandHandler;
import thor.bridge_tournament.presentation.telegram.handler.CommandHandler;
import thor.bridge_tournament.presentation.telegram.handler.MainCommandHandler;
import thor.bridge_tournament.presentation.telegram.handler.RegisterCommandHandler;
import thor.bridge_tournament.presentation.telegram.handler.TournamentCommandMenus;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.Mockito.*;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.callback;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.dispatcherForMenu;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.menuAction;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.message;

public class TournamentSessionRoutingTests {
    @Test
    public void shutdownNotifiesOnlyActiveChatsOnceAndOneFailedDeliveryDoesNotBlockOthers() throws Exception {
        UserSession session = mock(UserSession.class);
        CommandHandler command = selectionCommand(session);
        UserIdentityService identity = mock(UserIdentityService.class);
        when(identity.resolve(any(), isNull())).thenReturn(Optional.of(UUID.randomUUID()));
        TelegramClient client = mock(TelegramClient.class);
        var bot = new TelegramBotMainClass("test-token", new MainCommandHandler(List.of(command), identity),
                new ExceptionHandler(), mock(TelegramCommandMenu.class), client);
        bot.consume(message("/tournamentsettings"));
        Update secondUser = message("/tournamentsettings");
        secondUser.getMessage().setFrom(new User(5_000_000_002L, "Other player", false));
        bot.consume(secondUser);
        Update otherChat = message("/tournamentsettings");
        otherChat.getMessage().getChat().setId(101L);
        bot.consume(otherChat);
        when(client.execute(any(SendMessage.class))).thenAnswer(call -> {
            SendMessage sent = call.getArgument(0);
            if (sent.getChatId().equals("100")) throw new TelegramApiException("simulated blocked chat");
            return null;
        });
        bot.notifyActiveSessionsBeforeShutdown();
        bot.notifyActiveSessionsBeforeShutdown();
        bot.consume(message("123"));
        verify(client, times(2)).execute(any(SendMessage.class));
        verify(client).execute(argThat((SendMessage sent) -> sent.getChatId().equals("101") && sent.getText().contains("повторите команду")));
        verify(session, times(3)).cancel();
        verifyNoMoreInteractions(session);
    }

    @Test
    public void cancelledRegistrationDoesNotSaveAnyProfile() {
        UserIdentityService identity = mock(UserIdentityService.class);
        MainCommandHandler dispatcher = dispatcherForMenu(identity, TournamentCommandMenus::profileMenu,
                new RegisterCommandHandler(identity), new CancelCommandHandler());
        try (MockedConstruction<OkHttpTelegramClient> clients = mockConstruction(OkHttpTelegramClient.class)) {
            var bot = new TelegramBotMainClass("test-token", dispatcher, new ExceptionHandler(), mock(TelegramCommandMenu.class));
            bot.consume(message("/profile"));
            bot.consume(menuAction(clients.constructed().getFirst(), "register"));
            bot.consume(message("Анна"));
            bot.consume(message("Иванова"));
            bot.consume(message("/cancel"));
            bot.consume(message("2.5"));
            verify(identity, never()).register(any(), any());
        }
    }

    @Test
    public void cancelRemovesTheSessionBeforeFurtherInputCanModifyTournament() throws Exception {
        UserSession session = mock(UserSession.class);
        CommandHandler command = selectionCommand(session);
        UserIdentityService identity = mock(UserIdentityService.class);
        when(identity.resolve(any(), isNull())).thenReturn(Optional.of(UUID.randomUUID()));
        var dispatcher = new MainCommandHandler(List.of(command, new CancelCommandHandler()), identity);
        try (MockedConstruction<OkHttpTelegramClient> clients = mockConstruction(OkHttpTelegramClient.class)) {
            var bot = new TelegramBotMainClass("test-token", dispatcher, new ExceptionHandler(), mock(TelegramCommandMenu.class));
            bot.consume(message("/tournamentsettings"));
            bot.consume(message("/cancel"));
            bot.consume(message("123"));

            verify(session, never()).handleMessage(any(), any());
        }
    }

    @Test
    public void anotherUsersCancelAndCommandsForAnotherBotDoNotCancelOwnersDialog() throws Exception {
        UserSession session = mock(UserSession.class);
        CommandHandler command = selectionCommand(session);
        UserIdentityService identity = mock(UserIdentityService.class);
        when(identity.resolve(any(), isNull())).thenReturn(Optional.of(UUID.randomUUID()));
        var dispatcher = new MainCommandHandler(List.of(command, new CancelCommandHandler()), identity);
        try (MockedConstruction<OkHttpTelegramClient> clients = mockConstruction(OkHttpTelegramClient.class)) {
            var bot = new TelegramBotMainClass("test-token", dispatcher, new ExceptionHandler(), mock(TelegramCommandMenu.class));
            bot.consume(message("/tournamentsettings"));
            bot.consume(message("/cancel@AnotherBot"));
            Update someoneElse = message("/cancel");
            someoneElse.getMessage().setFrom(new User(5_000_000_002L, "Other user", false));
            bot.consume(someoneElse);
            Update answer = message("123");
            bot.consume(answer);

            verify(session).handleMessage(eq(answer), eq(clients.constructed().getFirst()));
        }
    }

    @Test
    public void menuButtonCanOpenAnActionAgainAfterAnotherCommandOrCancel() throws Exception {
        UserIdentityService identity = mock(UserIdentityService.class);
        UUID userId = UUID.randomUUID();
        when(identity.resolve(any(), isNull())).thenReturn(Optional.of(userId));
        when(identity.getTournamentContexts(any())).thenAnswer(call -> Map.of(
                call.<List<?>>getArgument(0).getFirst(), new UserTournamentContextDto(userId, null, null)));
        TelegramClient client = mock(TelegramClient.class);
        UserSession otherSession = mock(UserSession.class);
        UserSession boardSession = mock(UserSession.class);
        CommandHandler view = mock(CommandHandler.class);
        when(view.getCommand()).thenReturn(TelegramCommand.VIEW_BOARD);
        when(view.getName()).thenReturn(TelegramCommand.VIEW_BOARD.getName());
        when(view.getDescription()).thenReturn("Посмотреть сдачу");
        Update opened = message("/boards");
        when(view.handle(opened, client, userId)).thenReturn(Optional.of(boardSession));
        MainCommandHandler dispatcher = dispatcherForMenu(identity, TournamentCommandMenus::boardsMenu,
                view, selectionCommand(otherSession), new CancelCommandHandler());
        TelegramBotMainClass bot = new TelegramBotMainClass("test-token", dispatcher, new ExceptionHandler(),
                mock(TelegramCommandMenu.class), client);
        try {
            bot.consume(opened);
            String button = menuAction(client, view.getName()).getCallbackQuery().getData();
            bot.consume(message("/tournamentsettings"));
            Update foreign = callback(button);
            foreign.getCallbackQuery().setFrom(new User(5_000_000_002L, "Other player", false));
            bot.consume(foreign);
            verify(view, never()).handle(any(), any(), any());
            verify(otherSession, never()).cancel();

            bot.consume(callback(button));
            verify(otherSession).cancel();
            Update boardNumber = message("41");
            bot.consume(boardNumber);
            verify(boardSession).handleMessage(boardNumber, client);

            bot.consume(message("/cancel"));
            bot.consume(callback(button));
            verify(view, times(2)).handle(opened, client, userId);
        } finally {
            bot.notifyActiveSessionsBeforeShutdown();
        }
    }

    private CommandHandler selectionCommand(UserSession session) throws Exception {
        CommandHandler command = mock(CommandHandler.class);
        when(command.getName()).thenReturn("tournamentsettings");
        when(command.getDescription()).thenReturn("Выбрать игрока");
        when(command.canHandle("tournamentsettings")).thenReturn(true);
        when(command.getCommand()).thenReturn(TelegramCommand.fromName("tournamentsettings").orElseThrow());
        when(command.handle(any(), any(), any())).thenReturn(Optional.of(session));
        return command;
    }
}
