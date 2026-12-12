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
import thor.bridge_tournament.core.port.input.BoardProtocolService;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.presentation.html.HtmlProtocolCreator;
import thor.bridge_tournament.presentation.telegram.handler.MainCommandHandler;
import thor.bridge_tournament.presentation.telegram.handler.ViewBoardHandler;
import thor.bridge_tournament.presentation.telegram.handler.ViewBoardByTdHandler;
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
        when(protocols.getByIdAsPlayer(player, 41)).thenReturn(result);
        when(protocols.getByNumber(player, 7)).thenReturn(result);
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
        if (byId) verify(protocols).getByIdAsPlayer(player, 41);
        else verify(protocols).getByNumber(player, 7);
        verifyNoMoreInteractions(protocols);
        verify(client).execute(any(SendDocument.class));
        verifyNoMoreInteractions(client);
    }

    @Test
    public void directorsMenuUsesDirectorLookupEvenWhenTheActorAlsoHasAPlayerTournament() throws Exception {
        when(protocols.getByNumberAsDirector(player, 7)).thenReturn(new TournamentProtocolDto(board, Map.of(), "MP"));
        UserIdentityService identities = mock(UserIdentityService.class);
        Update start = message("/entriesbytd");
        ExternalIdentity identity = new ExternalIdentity(IdentityProvider.TELEGRAM, start.getMessage().getFrom().getId().toString());
        when(identities.resolve(identity, null)).thenReturn(Optional.of(player));
        TournamentContextDto playing = new TournamentContextDto(UUID.randomUUID(), TournamentStatus.STARTED, false);
        TournamentContextDto directing = new TournamentContextDto(UUID.randomUUID(), TournamentStatus.STARTED, false);
        when(identities.getTournamentContexts(any())).thenReturn(Map.of(identity, new UserTournamentContextDto(player, playing, directing)));
        MainCommandHandler dispatcher = dispatcherForMenu(identities, TournamentCommandMenus::entriesByTdMenu,
                new ViewBoardByTdHandler(protocols, new HtmlProtocolCreator()));
        UserSession session = dispatcher.handle(start, client, "entriesbytd").orElseThrow();

        assertEquals(List.of("Посмотреть сдачу"), selectionButtons(client).stream().map(button -> button.getText()).toList());
        assertFalse(session.handleMessage(menuAction(client, "viewboardbytd"), client));
        assertTrue(session.handleMessage(message("7"), client));
        verify(protocols).getByNumberAsDirector(player, 7);
        verifyNoMoreInteractions(protocols);
        verify(client).execute(any(SendDocument.class));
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
        when(protocols.getByIdAsPlayer(player, 41)).thenThrow(new DomainValidationException("Сдача ещё не сыграна"));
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
        when(protocols.getByIdAsPlayer(null, 41)).thenReturn(new TournamentProtocolDto(board, Map.of(), "MP"));
        assertTrue(session.handleMessage(message("41"), client));
        verify(protocols).getByIdAsPlayer(null, 41);
        assertThrows(thor.bridge_tournament.presentation.telegram.exception.CommandNotFoundException.class,
                () -> dispatcher.handle(message("/viewboard"), client, "viewboard"));
    }

}
