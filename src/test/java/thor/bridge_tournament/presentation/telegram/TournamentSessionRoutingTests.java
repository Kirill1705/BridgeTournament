package thor.bridge_tournament.presentation.telegram;

import org.junit.jupiter.api.Test;
import org.telegram.telegrambots.client.okhttp.OkHttpTelegramClient;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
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

class TournamentSessionRoutingTests {
    @Test
    void shutdownNotifiesOnlyActiveChatsOnceAndOneFailedDeliveryDoesNotBlockOthers() throws Exception {
        var session = mock(UserSession.class);
        var command = selectionCommand(session);
        var identity = mock(UserIdentityService.class);
        when(identity.resolve(any(), isNull())).thenReturn(Optional.of(UUID.randomUUID()));
        var client = mock(TelegramClient.class);
        var bot = new TelegramBotMainClass("test-token", new MainCommandHandler(List.of(command), identity),
                new ExceptionHandler(), mock(TelegramCommandMenu.class), client);
        bot.consume(message("/choose"));
        var secondUser = message("/choose");
        secondUser.getMessage().setFrom(new User(5_000_000_002L, "Other player", false));
        bot.consume(secondUser);
        var otherChat = message("/choose");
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
        verifyNoInteractions(session);
    }

    @Test
    void cancelledRegistrationDoesNotSaveAnyProfile() {
        var identity = mock(UserIdentityService.class);
        var dispatcher = new MainCommandHandler(List.of(new RegisterCommandHandler(identity), new CancelCommandHandler()), identity);
        try (var clients = mockConstruction(OkHttpTelegramClient.class)) {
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
    void cancelRemovesTheSessionBeforeFurtherInputCanModifyTournament() throws Exception {
        var session = mock(UserSession.class);
        var command = selectionCommand(session);
        var identity = mock(UserIdentityService.class);
        when(identity.resolve(any(), isNull())).thenReturn(Optional.of(UUID.randomUUID()));
        var dispatcher = new MainCommandHandler(List.of(command, new CancelCommandHandler()), identity);
        try (var clients = mockConstruction(OkHttpTelegramClient.class)) {
            var bot = new TelegramBotMainClass("test-token", dispatcher, new ExceptionHandler(), mock(TelegramCommandMenu.class));
            bot.consume(message("/choose"));
            bot.consume(message("/cancel"));
            bot.consume(message("123"));

            verify(session, never()).handleMessage(any(), any());
        }
    }

    @Test
    void anotherUsersCancelAndCommandsForAnotherBotDoNotCancelOwnersDialog() throws Exception {
        var session = mock(UserSession.class);
        var command = selectionCommand(session);
        var identity = mock(UserIdentityService.class);
        when(identity.resolve(any(), isNull())).thenReturn(Optional.of(UUID.randomUUID()));
        var dispatcher = new MainCommandHandler(List.of(command, new CancelCommandHandler()), identity);
        try (var clients = mockConstruction(OkHttpTelegramClient.class)) {
            var bot = new TelegramBotMainClass("test-token", dispatcher, new ExceptionHandler(), mock(TelegramCommandMenu.class));
            bot.consume(message("/choose"));
            bot.consume(message("/cancel@AnotherBot"));
            var someoneElse = message("/cancel");
            someoneElse.getMessage().setFrom(new User(5_000_000_002L, "Other user", false));
            bot.consume(someoneElse);
            var answer = message("123");
            bot.consume(answer);

            verify(session).handleMessage(eq(answer), eq(clients.constructed().getFirst()));
        }
    }

    private CommandHandler selectionCommand(UserSession session) throws Exception {
        var command = mock(CommandHandler.class);
        when(command.getName()).thenReturn("choose");
        when(command.getDescription()).thenReturn("Выбрать игрока");
        when(command.canHandle("choose")).thenReturn(true);
        when(command.handle(any(), any(), any())).thenReturn(Optional.of(session));
        return command;
    }
}
