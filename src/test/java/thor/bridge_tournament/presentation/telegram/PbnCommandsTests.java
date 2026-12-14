package thor.bridge_tournament.presentation.telegram;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Document;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.port.dto.UserTournamentContextDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentContextDto;
import thor.bridge_tournament.core.port.input.BoardService;
import thor.bridge_tournament.core.port.input.BoardDealService;
import thor.bridge_tournament.core.port.input.BoardDealService.TournamentDealClear;
import thor.bridge_tournament.core.port.input.BoardDealService.SharedDeal;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.presentation.telegram.handler.AddBoardHandler;
import thor.bridge_tournament.presentation.telegram.handler.AddPbnHandler;
import thor.bridge_tournament.presentation.telegram.handler.ClearTournamentDealsHandler;
import thor.bridge_tournament.presentation.telegram.handler.MainCommandHandler;
import thor.bridge_tournament.presentation.telegram.handler.TournamentCommandMenus;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.message;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.callback;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.dispatcherForMenu;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.menuAction;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.selectionButton;

public class PbnCommandsTests {
    private final BoardService boards = mock(BoardService.class);
    private final BoardDealService deals = mock(BoardDealService.class);
    private final TelegramFileUtils downloads = mock(TelegramFileUtils.class);
    private final PbnFiles files = new PbnFiles(downloads);
    private final TelegramClient client = mock(TelegramClient.class);

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void addBoardWaitsForOptionalPbnAndDoesNotAcceptAnotherUsersButton(boolean attachPbn) throws Exception {
        UserSession session = new AddBoardHandler(boards, files).handle(message("/addboard"), client, UUID.randomUUID()).orElseThrow();
        when(boards.addBoard(1)).thenReturn(107);
        when(boards.addBoard(1, "pbn-content")).thenReturn(108);
        when(downloads.downloadFileAndRead("pbn-file", client)).thenReturn("pbn-content");
        assertFalse(session.handleMessage(message("1"), client));
        verifyNoInteractions(boards);
        String skip = lastMessage().getReplyMarkup() instanceof org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup keyboard
                ? keyboard.getKeyboard().getFirst().getFirst().getCallbackData() : "";
        Update outsider = callback(skip);
        outsider.getCallbackQuery().setFrom(new User(42L, "Other", false));
        assertFalse(session.handleMessage(outsider, client));
        assertFalse(session.handleMessage(callback("board:skip:stale"), client));
        verifyNoInteractions(boards);
        assertTrue(session.handleMessage(attachPbn ? document("example.PBN") : callback(skip), client));
        if (attachPbn) verify(boards).addBoard(1, "pbn-content");
        else verify(boards).addBoard(1);
        assertTrue(lastMessage().getText().contains(attachPbn ? "108" : "107"));
    }

    @Test
    public void missingBoardErrorStillAllowsExplicitCreationWithoutDeal() throws Exception {
        UserSession session = new AddBoardHandler(boards, files).handle(message("/addboard"), client, UUID.randomUUID()).orElseThrow();
        session.handleMessage(message("99"), client);
        InlineKeyboardMarkup markup = (org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup) lastMessage().getReplyMarkup();
        String skip = markup.getKeyboard().getFirst().getFirst().getCallbackData();
        when(downloads.downloadFileAndRead("pbn-file", client)).thenReturn("missing-board");
        when(boards.addBoard(99, "missing-board")).thenThrow(new DomainValidationException("Сдача не найдена"));
        assertThrows(DomainValidationException.class, () -> session.handleMessage(document("example.pbn"), client));
        when(boards.addBoard(99)).thenReturn(11);
        assertTrue(session.handleMessage(callback(skip), client));
        verify(boards).addBoard(99);
    }

    @Test
    public void directorImportsPbnThroughTournamentDeals() throws Exception {
        UUID td = UUID.randomUUID();
        Update start = message("/tournament");
        ExternalIdentity identity = new ExternalIdentity(IdentityProvider.TELEGRAM, start.getMessage().getFrom().getId().toString());
        UserIdentityService identities = mock(UserIdentityService.class);
        when(identities.resolve(identity, null)).thenReturn(Optional.of(td));
        TournamentContextDto tournament = new TournamentContextDto(UUID.randomUUID(), TournamentStatus.FINISHED, false);
        when(identities.getTournamentContexts(any())).thenReturn(Map.of(identity, new UserTournamentContextDto(td, null, tournament)));
        AddPbnHandler importPbn = new AddPbnHandler(deals, files);
        assertFalse(importPbn.canHandle("addpbn"));
        MainCommandHandler dispatcher = dispatcherForMenu(identities, TournamentCommandMenus::tournamentMenu, importPbn);
        UserSession session = TournamentCommandsTests.openDirectorSection(dispatcher, client, TournamentMenu.DIRECTOR_DEALS);
        assertFalse(session.handleMessage(menuAction(client, importPbn.getName()), client));
        assertThrows(DomainValidationException.class, () -> session.handleMessage(document("wrong.txt"), client));
        verifyNoInteractions(downloads, deals);
        Update outsider = document("example.pbn");
        outsider.getMessage().setFrom(new User(42L, "Other", false));
        assertFalse(session.handleMessage(outsider, client));
        when(downloads.downloadFileAndRead("pbn-file", client)).thenReturn("pbn-content");
        when(deals.addPbn(td, "pbn-content")).thenReturn(7);
        assertTrue(session.handleMessage(document("example.pbn"), client));
        verify(deals).addPbn(td, "pbn-content");
        assertTrue(lastMessage().getText().contains("7"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    public void clearingEveryDealUsesTheTournamentNamedInTheConfirmation(boolean confirm) throws Exception {
        UUID director = UUID.randomUUID();
        UUID tournamentId = UUID.randomUUID();
        UserIdentityService identities = mock(UserIdentityService.class);
        when(identities.resolve(any(), isNull())).thenReturn(Optional.of(director));
        TournamentContextDto tournament = new TournamentContextDto(tournamentId, TournamentStatus.STARTED, false);
        when(identities.getTournamentContexts(any())).thenAnswer(call -> Map.of(call.<List<?>>getArgument(0).getFirst(),
                new UserTournamentContextDto(director, null, tournament)));
        TournamentDealClear plan = new TournamentDealClear(tournamentId, "Вечерний турнир",
                List.of(new SharedDeal(45, 7, List.of(UUID.randomUUID()))));
        when(deals.prepareTournamentDealClear(director)).thenReturn(plan);
        when(deals.clearTournamentDeals(director, plan)).thenReturn(3);
        MainCommandHandler dispatcher = dispatcherForMenu(identities, TournamentCommandMenus::tournamentMenu,
                new ClearTournamentDealsHandler(deals));
        UserSession session = TournamentCommandsTests.openDirectorSection(dispatcher, client, TournamentMenu.DIRECTOR_DEALS);
        assertFalse(session.handleMessage(menuAction(client, TelegramCommand.CLEAR_TOURNAMENT_DEALS.getName()), client));
        assertTrue(lastMessage().getText().contains("Вечерний турнир"));
        assertTrue(lastMessage().getText().contains("Общие сдачи [7]"));
        verify(deals, never()).clearTournamentDeals(any(), any());
        assertTrue(session.handleMessage(callback(selectionButton(client, confirm ? ":clear" : ":cancel")), client));
        verify(deals, times(confirm ? 1 : 0)).clearTournamentDeals(director, plan);
        if (confirm) assertTrue(lastMessage().getText().contains("очищено сдач: 3"));
    }

    private Update document(String name) {
        Update update = message("file");
        update.getMessage().setText(null);
        var document = new Document();
        document.setFileId("pbn-file");
        document.setFileName(name);
        update.getMessage().setDocument(document);
        return update;
    }

    private SendMessage lastMessage() {
        return mockingDetails(client).getInvocations().stream().map(call -> call.getArgument(0))
                .filter(SendMessage.class::isInstance).map(SendMessage.class::cast).reduce((first, second) -> second).orElseThrow();
    }
}
