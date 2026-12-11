package thor.bridge_tournament.presentation.telegram;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedConstruction;
import org.telegram.telegrambots.client.okhttp.OkHttpTelegramClient;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.presentation.telegram.exception.ExceptionHandler;
import thor.bridge_tournament.presentation.telegram.handler.CommandHandler;
import thor.bridge_tournament.presentation.telegram.handler.MainCommandHandler;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.message;

public class CommandSuggestionsTests {
    @ParameterizedTest
    @ValueSource(strings = {"/addtournamnetentry", "ADDTOURNAMNETENTRY@BridgeTournamentBot 7", "addtournmententry",
            "addxtournamententry", "addtournamententrx"})
    public void handlesTranspositionsMissingExtraAndReplacedLettersAndNormalizesCommand(String input) {
        assertEquals(List.of("addtournamententry"), CommandSuggestions.find(input,
                List.of("addentry", "join", "addtournamententry", "tournamentresults")));
    }

    @Test
    public void usesOneEditForShortCommandsAndTwoForLongCommands() {
        assertEquals(List.of("join"), CommandSuggestions.find("jion", List.of("join")));
        assertTrue(CommandSuggestions.find("jxxn", List.of("join")).isEmpty());
        assertEquals(List.of("movementcard"), CommandSuggestions.find("movexentcarx", List.of("movementcard")));
        assertTrue(CommandSuggestions.find("xovexentcarx", List.of("movementcard")).isEmpty());
        assertTrue(CommandSuggestions.find("join", List.of("join")).isEmpty());
    }

    @Test
    public void allowsTranspositionFollowedByInsertionInTheSamePartOfTheWord() {
        assertEquals(List.of("abczzzz"), CommandSuggestions.find("cazzzz", List.of("abczzzz")));
    }

    @Test
    public void returnsAtMostThreeDistinctNamesOrderedByDistanceThenAlphabetically() {
        assertEquals(List.of("abcde", "abcdeg", "abcdex"), CommandSuggestions.find("abcdef",
                List.of("abxxef", "abcdex", "abcdeg", "abcde", "ABCDE")));
        assertTrue(CommandSuggestions.find("", List.of("help")).isEmpty());
        assertTrue(CommandSuggestions.find("x".repeat(4096), List.of("help", "addtournamententry")).isEmpty());
    }

    @Test
    public void botShowsSuggestionsWithoutExecutingCommandOrRegisteringTheUser() throws Exception {
        UserIdentityService identities = mock(UserIdentityService.class);
        CommandHandler entry = command("addtournamententry");
        var dispatcher = new MainCommandHandler(List.of(entry, command("addentry"), command("addboard")), identities);
        try (MockedConstruction<OkHttpTelegramClient> clients = mockConstruction(OkHttpTelegramClient.class)) {
            var bot = new TelegramBotMainClass("test-token", dispatcher, new ExceptionHandler(), mock(TelegramCommandMenu.class));
            bot.consume(message("/ADDBAORD@BridgeTournamentBot 7"));
            ArgumentCaptor<SendMessage> response = ArgumentCaptor.forClass(SendMessage.class);
            verify(clients.constructed().getFirst()).execute(response.capture());
            assertEquals("Такой команды не существует (пока что)\nВозможно, вы имели в виду:\n/addboard",
                    response.getValue().getText());
            assertThrows(thor.bridge_tournament.presentation.telegram.exception.CommandNotFoundException.class,
                    () -> dispatcher.handle(message("/addtournamententry"), mock(TelegramClient.class), "addtournamententry"));
            assertFalse(dispatcher.suggestCommands("addtournamnetentry").contains("addtournamententry"));
            assertFalse(dispatcher.suggestCommands("addnetry").contains("addentry"));
            verify(entry, never()).handle(any(), any(), any());
            verifyNoInteractions(identities);
        }
    }

    @Test
    public void unrelatedUnknownInputKeepsFallbackAndCommandsForOtherBotsAreIgnored() throws Exception {
        UserIdentityService identities = mock(UserIdentityService.class);
        var dispatcher = new MainCommandHandler(List.of(command("addtournamententry")), identities);
        try (MockedConstruction<OkHttpTelegramClient> clients = mockConstruction(OkHttpTelegramClient.class)) {
            var bot = new TelegramBotMainClass("test-token", dispatcher, new ExceptionHandler(), mock(TelegramCommandMenu.class));
            bot.consume(message("/addtournamnetentry@OtherBot"));
            verify(clients.constructed().getFirst(), never()).execute(any(SendMessage.class));
            bot.consume(message("/xxxxxx"));
            ArgumentCaptor<SendMessage> response = ArgumentCaptor.forClass(SendMessage.class);
            verify(clients.constructed().getFirst()).execute(response.capture());
            assertEquals("Такой команды не существует (пока что)", response.getValue().getText());
            verifyNoInteractions(identities);
        }
    }

    private CommandHandler command(String name) {
        CommandHandler handler = mock(CommandHandler.class);
        when(handler.getName()).thenReturn(name);
        when(handler.getCommand()).thenReturn(TelegramCommand.fromName(name).orElseThrow());
        when(handler.getDescription()).thenReturn("Описание");
        when(handler.canHandle(name)).thenReturn(true);
        return handler;
    }
}
