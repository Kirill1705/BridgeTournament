package thor.bridge_tournament.presentation.telegram;

import org.junit.jupiter.api.Test;
import org.telegram.telegrambots.client.okhttp.OkHttpTelegramClient;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import org.mockito.MockedConstruction;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.presentation.telegram.exception.ExceptionHandler;
import thor.bridge_tournament.presentation.telegram.handler.CancelCommandHandler;
import thor.bridge_tournament.presentation.telegram.handler.CommandHandler;
import thor.bridge_tournament.presentation.telegram.handler.MainCommandHandler;
import thor.bridge_tournament.presentation.telegram.handler.RegisterCommandHandler;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.Mockito.*;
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
        bot.consume(message("/addtd"));
        Update secondUser = message("/addtd");
        secondUser.getMessage().setFrom(new User(5_000_000_002L, "Other player", false));
        bot.consume(secondUser);
        Update otherChat = message("/addtd");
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
        var dispatcher = new MainCommandHandler(List.of(new RegisterCommandHandler(identity), new CancelCommandHandler()), identity);
        try (MockedConstruction<OkHttpTelegramClient> clients = mockConstruction(OkHttpTelegramClient.class)) {
            var bot = new TelegramBotMainClass("test-token", dispatcher, new ExceptionHandler(), mock(TelegramCommandMenu.class));
            bot.consume(message("/register"));
            bot.consume(message("Анна"));
            bot.consume(message("Иванова"));
            bot.consume(message("/cancel"));
            bot.consume(message("2.5"));
            verifyNoInteractions(identity);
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
            bot.consume(message("/addtd"));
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
            bot.consume(message("/addtd"));
            bot.consume(message("/cancel@AnotherBot"));
            Update someoneElse = message("/cancel");
            someoneElse.getMessage().setFrom(new User(5_000_000_002L, "Other user", false));
            bot.consume(someoneElse);
            Update answer = message("123");
            bot.consume(answer);

            verify(session).handleMessage(eq(answer), eq(clients.constructed().getFirst()));
        }
    }

    private CommandHandler selectionCommand(UserSession session) throws Exception {
        CommandHandler command = mock(CommandHandler.class);
        when(command.getName()).thenReturn("addtd");
        when(command.getDescription()).thenReturn("Выбрать игрока");
        when(command.canHandle("addtd")).thenReturn(true);
        when(command.getCommand()).thenReturn(TelegramCommand.fromName("addtd").orElseThrow());
        when(command.handle(any(), any(), any())).thenReturn(Optional.of(session));
        return command;
    }
}
