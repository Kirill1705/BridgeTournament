package thor.bridge_tournament.presentation.telegram;

import thor.bridge_tournament.core.port.dto.UserTournamentContextDto;
import thor.bridge_tournament.presentation.telegram.handler.TournamentCommandMenus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.telegram.telegrambots.meta.api.methods.send.SendDocument;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentContextDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentProtocolDto;
import thor.bridge_tournament.core.port.dto.tournament_result.BoardViewDto;
import thor.bridge_tournament.core.port.dto.tournament_result.BoardViewDto.UnplayedBoard;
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

import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.dispatcherForMenu;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.menuAction;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.selectionButtons;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.message;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.callback;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.selectionButton;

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
        when(protocols.viewAsCurrentRole(player, byId ? 41 : 7, byId, null)).thenReturn(new BoardViewDto(result, null));
        UserIdentityService identities = mock(UserIdentityService.class);
        Update start = message("/boards");
        ExternalIdentity identity = new ExternalIdentity(IdentityProvider.TELEGRAM, start.getMessage().getFrom().getId().toString());
        when(identities.resolve(identity, null)).thenReturn(Optional.of(player));
        TournamentContextDto tournament = new TournamentContextDto(UUID.randomUUID(), TournamentStatus.STARTED, false);
        when(identities.getTournamentContexts(any())).thenReturn(Map.of(identity, new UserTournamentContextDto(player, tournament, null)));
        UserSession session = dispatcherForMenu(identities, true, TournamentCommandMenus::boardsMenu, handler)
                .handle(start, client, "boards").orElseThrow();
        assertEquals(List.of("По внутреннему ID", "По номеру в турнире"),
                selectionButtons(client).stream().map(button -> button.getText()).toList());
        assertFalse(session.handleMessage(message("7"), client));
        verifyNoInteractions(protocols);
        assertFalse(session.handleMessage(menuAction(client, byId ? "id" : "number"), client));
        assertFalse(session.handleMessage(menuAction(client, "viewboard"), client));
        SendMessage prompt = mockingDetails(client).getInvocations().stream().map(call -> call.getArgument(0))
                .filter(SendMessage.class::isInstance).map(SendMessage.class::cast).toList().getLast();
        assertTrue(prompt.getText().contains(byId ? "внутренний ID" : "номер сдачи"));
        assertNull(prompt.getReplyMarkup());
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
        verify(protocols).viewAsCurrentRole(player, byId ? 41 : 7, byId, null);
        verifyNoMoreInteractions(protocols);
        verify(client).execute(any(SendDocument.class));
        verifyNoMoreInteractions(client);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    public void directorWhoAlsoPlaysGetsTheProtocolOnlyAfterAcceptingTheWarning(boolean accept) throws Exception {
        UserIdentityService identities = mock(UserIdentityService.class);
        Update start = message("/boards");
        ExternalIdentity identity = new ExternalIdentity(IdentityProvider.TELEGRAM, start.getMessage().getFrom().getId().toString());
        when(identities.resolve(identity, null)).thenReturn(Optional.of(player));
        TournamentContextDto tournament = new TournamentContextDto(UUID.randomUUID(), TournamentStatus.STARTED, false);
        when(identities.getTournamentContexts(any())).thenReturn(Map.of(identity, new UserTournamentContextDto(player, tournament, tournament)));
        UnplayedBoard warning = new UnplayedBoard(tournament.id(), board.id(), board.number());
        when(protocols.viewAsCurrentRole(player, 7, false, null)).thenReturn(new BoardViewDto(null, warning));
        when(protocols.viewAsCurrentRole(player, 7, false, warning))
                .thenReturn(new BoardViewDto(new TournamentProtocolDto(board, Map.of(), "MP"), null));
        MainCommandHandler dispatcher = dispatcherForMenu(identities, TournamentCommandMenus::boardsMenu, handler);
        UserSession session = dispatcher.handle(start, client, "boards").orElseThrow();

        assertFalse(session.handleMessage(menuAction(client, "viewboard"), client));
        assertFalse(session.handleMessage(message("7"), client));
        verify(client, never()).execute(any(SendDocument.class));
        assertTrue(mockingDetails(client).getInvocations().stream().map(call -> call.getArgument(0))
                .filter(SendMessage.class::isInstance).map(SendMessage.class::cast)
                .anyMatch(sent -> sent.getText().contains("Вы ещё не играли сдачу №7")));
        String selection = selectionButton(client, accept ? ":view" : ":cancel");
        assertTrue(session.handleMessage(callback(selection), client));
        verify(client, times(accept ? 1 : 0)).execute(any(SendDocument.class));
        verify(protocols, times(accept ? 1 : 0)).viewAsCurrentRole(player, 7, false, warning);
    }

    @Test
    public void aPlayerWithoutATelegramUsernameStillHasTheirPermissionChecked() throws Exception {
        Update start = message("/boards");
        UserIdentityService identities = mock(UserIdentityService.class);
        ExternalIdentity identity = new ExternalIdentity(IdentityProvider.TELEGRAM, start.getMessage().getFrom().getId().toString());
        when(identities.resolve(identity, null)).thenReturn(Optional.of(player));
        when(identities.getTournamentContexts(any())).thenReturn(Map.of(identity, new UserTournamentContextDto(player, null, null)));
        MainCommandHandler dispatcher = dispatcherForMenu(identities, TournamentCommandMenus::boardsMenu, handler);
        UserSession session = dispatcher.handle(start, client, "boards").orElseThrow();
        assertFalse(session.handleMessage(menuAction(client, "viewboard"), client));
        when(protocols.viewAsCurrentRole(player, 41, true, null)).thenThrow(new DomainValidationException("Сдача ещё не сыграна"));
        assertThrows(DomainValidationException.class, () -> session.handleMessage(message("41"), client));
        verify(client, never()).execute(any(SendDocument.class));
        verify(identities).resolve(identity, null);
    }

    @Test
    public void unregisteredUsersCanOpenOnlyTheViewButtonInThePublicBoardMenu() throws Exception {
        UserIdentityService identities = mock(UserIdentityService.class);
        MainCommandHandler dispatcher = dispatcherForMenu(identities, TournamentCommandMenus::boardsMenu, handler);
        UserSession session = dispatcher.handle(message("/boards"), client, "boards").orElseThrow();

        assertEquals(List.of("Посмотреть сдачу"), selectionButtons(client).stream().map(button -> button.getText()).toList());
        assertFalse(session.handleMessage(menuAction(client, "viewboard"), client));
        when(protocols.viewAsCurrentRole(null, 41, true, null))
                .thenReturn(new BoardViewDto(new TournamentProtocolDto(board, Map.of(), "MP"), null));
        assertTrue(session.handleMessage(message("41"), client));
        verify(protocols).viewAsCurrentRole(null, 41, true, null);
        assertThrows(thor.bridge_tournament.presentation.telegram.exception.CommandNotFoundException.class,
                () -> dispatcher.handle(message("/viewboard"), client, "viewboard"));
    }

}
