package thor.bridge_tournament.presentation.telegram;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.telegram.telegrambots.meta.api.methods.send.SendDocument;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentChoiceDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentProtocolDto;
import thor.bridge_tournament.core.port.input.BoardProtocolService;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.presentation.html.HtmlProtocolCreator;
import thor.bridge_tournament.presentation.telegram.handler.MainCommandHandler;
import thor.bridge_tournament.presentation.telegram.handler.ViewBoardHandler;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.callback;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.message;

public class ViewBoardCommandsTests {
    private final UUID player = UUID.randomUUID();
    private final BoardProtocolService protocols = mock(BoardProtocolService.class);
    private final TelegramClient client = mock(TelegramClient.class);
    private final ViewBoardHandler handler = new ViewBoardHandler(protocols, new HtmlProtocolCreator());
    private final BoardDto board = new BoardDto(41, 7, "N", "-");

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    public void requireAnExplicitLookupModeThenSendOnlyTheHtmlDocument(boolean byId) throws Exception {
        TournamentProtocolDto result = new TournamentProtocolDto(board, Map.of(), "MP");
        when(protocols.getById(player, 41)).thenReturn(result);
        when(protocols.getByNumber(player, 7)).thenReturn(result);
        UserSession session = handler.handle(message("/viewboard"), client, player).orElseThrow();
        InlineKeyboardMarkup buttons = buttons();
        assertEquals(List.of("По внутреннему ID", "По номеру в турнире"),
                buttons.getKeyboard().getFirst().stream().map(button -> button.getText()).toList());
        assertFalse(session.handleMessage(message("7"), client));
        verifyNoInteractions(protocols);
        assertFalse(session.handleMessage(callback(buttons.getKeyboard().getFirst().get(byId ? 0 : 1).getCallbackData()), client));
        clearInvocations(client);
        when(client.execute(any(SendDocument.class))).thenAnswer(call -> {
            SendDocument document = call.getArgument(0);
            String html = Files.readString(document.getDocument().getNewMediaFile().toPath());
            assertTrue(html.contains("Сдача 7"));
            assertTrue(html.contains("Результаты этой сдачи ещё не введены."));
            assertNull(document.getCaption());
            assertEquals("board-7-protocol.html", document.getDocument().getMediaName());
            return null;
        });
        assertTrue(session.handleMessage(message(byId ? "41" : "7"), client));
        if (byId) {
            verify(protocols).getTournamentChoices(player, 41);
            verify(protocols).getById(player, 41);
        }
        else verify(protocols).getByNumber(player, 7);
        verifyNoMoreInteractions(protocols);
        verify(client).execute(any(SendDocument.class));
        verifyNoMoreInteractions(client);
    }

    @Test
    public void aLinkedBoardByIdUsesTheTournamentSelectedAfterEnteringTheId() throws Exception {
        UUID directorTournament = UUID.randomUUID();
        when(protocols.getTournamentChoices(player, 41)).thenReturn(List.of(
                new TournamentChoiceDto(UUID.randomUUID(), "Клуб", false),
                new TournamentChoiceDto(directorTournament, "Кубок", true)));
        when(protocols.getById(player, 41, directorTournament)).thenReturn(new TournamentProtocolDto(board, Map.of(), "MP"));
        UserSession session = handler.handle(message("/viewboard"), client, player).orElseThrow();
        assertFalse(session.handleMessage(callback(buttons().getKeyboard().getFirst().getFirst().getCallbackData()), client));
        clearInvocations(client);
        assertFalse(session.handleMessage(message("41"), client));
        verify(client, never()).execute(any(SendDocument.class));
        assertTrue(session.handleMessage(callback(buttons().getKeyboard().getLast().getFirst().getCallbackData()), client));
        verify(protocols).getById(player, 41, directorTournament);
        verify(protocols, never()).getById(player, 41);
        verify(client).execute(any(SendDocument.class));
    }

    @Test
    public void aPlayerWithoutATelegramUsernameStillHasTheirPermissionChecked() throws Exception {
        Update start = message("/viewboard");
        UserIdentityService identities = mock(UserIdentityService.class);
        ExternalIdentity identity = new ExternalIdentity(IdentityProvider.TELEGRAM, start.getMessage().getFrom().getId().toString());
        when(identities.resolve(identity, null)).thenReturn(Optional.of(player));
        UserSession session = new MainCommandHandler(List.of(handler), identities).handle(start, client, "viewboard").orElseThrow();
        session.handleMessage(callback(buttons().getKeyboard().getFirst().getFirst().getCallbackData()), client);
        when(protocols.getById(player, 41)).thenThrow(new DomainValidationException("Сдача ещё не сыграна"));
        assertThrows(DomainValidationException.class, () -> session.handleMessage(message("41"), client));
        verify(client, never()).execute(any(SendDocument.class));
        verify(identities).resolve(identity, null);
    }

    private InlineKeyboardMarkup buttons() throws Exception {
        ArgumentCaptor<SendMessage> sent = ArgumentCaptor.forClass(SendMessage.class);
        verify(client).execute(sent.capture());
        return assertInstanceOf(InlineKeyboardMarkup.class, sent.getValue().getReplyMarkup());
    }
}
