package thor.bridge_tournament.presentation.telegram;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.telegram.telegrambots.client.okhttp.OkHttpTelegramClient;
import org.telegram.telegrambots.meta.api.methods.commands.SetMyCommands;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.chat.Chat;
import org.telegram.telegrambots.meta.api.objects.commands.BotCommand;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.core.port.input.UserService;
import thor.bridge_tournament.presentation.telegram.exception.ExceptionHandler;
import thor.bridge_tournament.presentation.telegram.handler.*;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TelegramCommandMenuTests {
    @Test
    void menuContainsOnlySelectedCommandsInRequestedOrderWhileHelpListsAllHandlers() throws Exception {
        var names = List.of("help", "create", "nextround", "register", "joinwithoutpartner",
                "addtournamententry", "movementcard", "addentry", "join");
        var handlers = names.stream().map(name -> {
            var handler = mock(CommandHandler.class);
            when(handler.getName()).thenReturn(name);
            when(handler.getDescription()).thenReturn("Описание " + name);
            return handler;
        }).toList();
        var dispatcher = new MainCommandHandler(handlers, mock(UserIdentityService.class));
        try (var clients = mockConstruction(OkHttpTelegramClient.class)) {
            new TelegramBotMainClass("test-token", dispatcher, new ExceptionHandler());
            var menu = ArgumentCaptor.forClass(SetMyCommands.class);
            verify(clients.constructed().getFirst()).execute(menu.capture());
            assertEquals(List.of("addentry", "addtournamententry", "join", "joinwithoutpartner",
                    "movementcard", "nextround"),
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
        assertEquals(names.stream().map(name -> "/" + name + " - Описание " + name + "\n")
                .reduce("", String::concat), help.getValue().getText());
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
}
