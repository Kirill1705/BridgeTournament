package thor.bridge_tournament.presentation.telegram;

import thor.bridge_tournament.core.port.dto.UserTournamentContextDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentContextDto;
import thor.bridge_tournament.presentation.telegram.handler.TournamentCommandMenus;
import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.io.TempDir;
import org.telegram.telegrambots.meta.api.methods.send.SendDocument;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageText;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import org.mockito.ArgumentCaptor;
import thor.bridge_tournament.core.exception.TournamentEntryConflictException;
import thor.bridge_tournament.core.exception.TournamentNotFoundException;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.board.PairBoardResult;
import thor.bridge_tournament.core.port.dto.board.RawBoardEntry;
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentPlayers;
import thor.bridge_tournament.core.port.dto.tournament.TournamentEntryConflictDto;
import thor.bridge_tournament.core.port.input.TournamentBoardEntryService;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.input.TournamentEntryOptionsService;
import thor.bridge_tournament.core.port.input.TournamentEntryOptionsService.DirectorEntryContext;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.presentation.html.HtmlProtocolCreator;
import thor.bridge_tournament.presentation.telegram.handler.AddTournamentEntryByTdHandler;
import thor.bridge_tournament.presentation.telegram.handler.MainCommandHandler;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.dispatcherForMenu;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.menuAction;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.callback;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.message;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.selectionButton;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.selectionButtons;

public class TournamentDirectorEntryCommandsTests {
    private final UserDto td = user("director");
    private final UserDto first = user("first");
    private final UserDto partner = user("partner");
    private final UserDto second = user("second");
    private final TournamentEntryOptionsService options = mock(TournamentEntryOptionsService.class);
    private final TournamentService tournaments = mock(TournamentService.class);
    private final TournamentBoardEntryService entries = mock(TournamentBoardEntryService.class);
    private final UserIdentityService identities = mock(UserIdentityService.class);
    private final HtmlProtocolCreator protocols = mock(HtmlProtocolCreator.class);
    private final TelegramClient client = mock(TelegramClient.class);
    @TempDir private Path tempDir;

    @BeforeEach
    public void defaults() throws Exception {
        when(options.getDirectorEntryContext(td.id())).thenReturn(new DirectorEntryContext(true, false));
        when(tournaments.getTds(td.id())).thenReturn(List.of(td));
        when(tournaments.getAllPlayers(td.id())).thenReturn(new TournamentPlayers(List.of(), List.of(
                new PairDto(UUID.randomUUID(), first, partner), new PairDto(UUID.randomUUID(), second, user("other")))));
        when(identities.resolve(any(), isNull())).thenReturn(Optional.of(td.id()));
        when(client.execute(any(SendMessage.class))).thenAnswer(invocation -> {
            Message sent = message("input").getMessage();
            sent.setMessageId(123);
            return sent;
        });
        when(entries.addTournamentBoardEntryByTd(eq(td.id()), eq(1), any(), eq(first.id()), eq(second.id())))
                .thenReturn(new PairBoardResult(UUID.randomUUID(), "MP", 420, 50, Map.of()));
        when(protocols.create(anyMap(), anyString())).thenAnswer(invocation ->
                Files.createTempFile(tempDir, "protocol-", ".html").toFile());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void commandResolvesDirectorAndBothRepresentativesThenUsesSharedEntryWizard(boolean leadWarning) throws Exception {
        if (leadWarning) when(entries.addTournamentBoardEntryByTd(eq(td.id()), eq(1), any(), eq(first.id()), eq(second.id())))
                .thenReturn(new PairBoardResult(UUID.randomUUID(), "MP", 420, 50, Map.of(), null, "Карта cK отсутствует в руке E"));
        UserTournamentContextDto context = new UserTournamentContextDto(td.id(), null,
                new TournamentContextDto(UUID.randomUUID(), TournamentStatus.STARTED, true));
        when(identities.getTournamentContexts(any())).thenReturn(Map.of(
                new ExternalIdentity(IdentityProvider.TELEGRAM, "5000000001"), context));
        MainCommandHandler dispatcher = dispatcherForMenu(identities, TournamentCommandMenus::tournamentMenu, handler());
        UserSession session = TournamentCommandsTests.openDirectorSection(dispatcher, client, TournamentMenu.RESULTS);
        assertFalse(session.handleMessage(menuAction(client, "addtournamententrybytd"), client));
        assertFalse(session.handleMessage(select(first), client));
        assertFalse(session.handleMessage(select(second), client));
        assertFalse(session.handleMessage(message("1"), client));
        verifyNoInteractions(entries);
        for (String input : List.of("4", "SPADES", "N", "CLUBS", "K", "=")) {
            assertFalse(session.handleMessage(button(input), client));
        }
        verifyNoInteractions(entries);
        assertTrue(session.handleMessage(button("ok"), client));
        ArgumentCaptor<EditMessageText> edited = org.mockito.ArgumentCaptor.forClass(EditMessageText.class);
        verify(client, atLeastOnce()).execute(edited.capture());
        assertEquals(leadWarning, edited.getValue().getText().contains("Предупреждение:"));
        verify(entries).addTournamentBoardEntryByTd(td.id(), 1, new RawBoardEntry("4S", "N", "CK", 0), first.id(), second.id());
        verify(entries, never()).addTournamentBoardEntryForPlayer(any(), anyInt(), any(), isNull());
        verifyNoInteractions(protocols);
        verify(client, never()).execute(any(SendDocument.class));
    }

    @Test
    public void unpairedAndSamePairPlayersAreNotOfferedAndForgedButtonsAreIgnored() throws Exception {
        UserDto unpaired = user("unpaired");
        List<PairDto> pairs = tournaments.getAllPlayers(td.id()).pairs();
        when(tournaments.getAllPlayers(td.id())).thenReturn(new TournamentPlayers(List.of(unpaired), pairs));
        UserSession session = handler().handle(message("/addtournamententrybytd"), client, td.id()).orElseThrow();
        assertFalse(session.handleMessage(message("missing"), client));
        Update firstChoice = select(first);
        assertFalse(session.handleMessage(button(firstChoice.getCallbackQuery().getData().replace(first.id().toString(), unpaired.id().toString())), client));
        assertFalse(session.handleMessage(firstChoice, client));
        assertTrue(selectionButtons(client).stream().noneMatch(button -> button.getCallbackData().endsWith(partner.id().toString())
                || button.getCallbackData().endsWith(first.id().toString())));
        assertFalse(session.handleMessage(firstChoice, client));
        verifyNoInteractions(entries);
        assertFalse(session.handleMessage(select(second), client));
        assertFalse(session.handleMessage(message("1"), client));
        assertFalse(session.handleMessage(button("pass"), client));
        assertTrue(session.handleMessage(button("ok"), client));
        verify(entries).addTournamentBoardEntryByTd(td.id(), 1, new RawBoardEntry("pass", null, null, 0), first.id(), second.id());
    }

    @Test
    public void freeTournamentAsksBoardFirstAndOffersPairsInsteadOfIndividualPlayers() throws Exception {
        when(options.getDirectorEntryContext(td.id())).thenReturn(new DirectorEntryContext(false, false));
        List<PairDto> pairs = tournaments.getAllPlayers(td.id()).pairs();
        clearInvocations(tournaments);
        when(options.getAvailablePairsByTd(td.id(), 1, null)).thenReturn(pairs);
        when(options.getAvailablePairsByTd(td.id(), 1, first.id())).thenReturn(List.of(pairs.getLast()));
        UserSession session = handler().handle(message("/addtournamententrybytd"), client, td.id()).orElseThrow();
        verify(options, never()).getAvailablePairsByTd(any(), anyInt(), any());
        assertFalse(session.handleMessage(message("1"), client));
        assertFalse(session.handleMessage(button(selectionButton(client, ":pair:" + pairs.getFirst().id())), client));
        // A username of either member selects the same pair and passes its first player's UUID.
        assertFalse(session.handleMessage(message("@other"), client));
        assertFalse(session.handleMessage(button("pass"), client));
        assertTrue(session.handleMessage(button("ok"), client));
        verify(entries).addTournamentBoardEntryByTd(td.id(), 1, new RawBoardEntry("pass", null, null, 0), first.id(), second.id());
        verify(tournaments, never()).getAllPlayers(any());
        verify(options).getAvailablePairsByTd(td.id(), 1, first.id());
    }

    @Test
    public void changedConflictIsShownAgainAndOldYesButtonCannotConfirmTheNewSnapshot() throws Exception {
        TournamentEntryConflictException old = conflict();
        TournamentEntryConflictException fresh = conflict();
        when(entries.addTournamentBoardEntryByTd(eq(td.id()), eq(1), any(), eq(first.id()), eq(second.id()), eq(old.getConflicts())))
                .thenThrow(fresh);
        when(entries.addTournamentBoardEntryByTd(eq(td.id()), eq(1), any(), eq(first.id()), eq(second.id()), eq(fresh.getConflicts())))
                .thenReturn(new PairBoardResult(UUID.randomUUID(), "MP", 0, 50, Map.of()));
        UserSession session = conflictingSession(old);
        String oldYes = replacementButton("yes");
        assertFalse(session.handleMessage(button(oldYes), client));
        String newYes = replacementButton("yes");
        assertNotEquals(oldYes, newYes);
        ArgumentCaptor<EditMessageText> edited = org.mockito.ArgumentCaptor.forClass(EditMessageText.class);
        verify(client, atLeastOnce()).execute(edited.capture());
        assertTrue(edited.getValue().getText().contains("Конфликтующие встречи изменились"));
        assertFalse(session.handleMessage(button(oldYes), client));
        verify(entries, never()).addTournamentBoardEntryByTd(any(), anyInt(), any(), any(), any(), eq(fresh.getConflicts()));
        assertTrue(session.handleMessage(button(newYes), client));
        verify(entries).addTournamentBoardEntryByTd(td.id(), 1, new RawBoardEntry("pass", null, null, 0), first.id(), second.id(), fresh.getConflicts());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void conflictShowsMeetingSidesAndAuthorAndReplacementRequiresYes(boolean confirm) throws Exception {
        TournamentEntryConflictException conflict = conflict();
        when(entries.addTournamentBoardEntryByTd(eq(td.id()), eq(1), any(), eq(first.id()), eq(second.id()), eq(conflict.getConflicts())))
                .thenReturn(new PairBoardResult(UUID.randomUUID(), "MP", 0, 50, Map.of()));
        UserSession session = conflictingSession(conflict);
        ArgumentCaptor<EditMessageText> edited = org.mockito.ArgumentCaptor.forClass(EditMessageText.class);
        verify(client, atLeastOnce()).execute(edited.capture());
        assertTrue(edited.getValue().getText().contains("На сдаче 1 выбранные пары уже участвуют в других встречах"));
        assertTrue(edited.getValue().getText().contains("Автор: "));
        assertTrue(edited.getValue().getText().contains("Автор: Петров Пётр"));
        assertEquals(List.of("Да", "Нет"), edited.getValue().getReplyMarkup().getKeyboard().stream().flatMap(List::stream)
                .map(button -> button.getText()).toList());
        assertFalse(session.handleMessage(button("ok"), client));
        assertTrue(session.handleMessage(button(replacementButton(confirm ? "yes" : "no")), client));
        verify(entries, times(confirm ? 1 : 0)).addTournamentBoardEntryByTd(td.id(), 1,
                new RawBoardEntry("pass", null, null, 0), first.id(), second.id(), conflict.getConflicts());
    }

    private UserSession conflictingSession(TournamentEntryConflictException conflict) throws Exception {
        when(options.getDirectorEntryContext(td.id())).thenReturn(new DirectorEntryContext(false, false));
        List<PairDto> pairs = tournaments.getAllPlayers(td.id()).pairs();
        when(options.getAvailablePairsByTd(td.id(), 1, null)).thenReturn(pairs);
        when(options.getAvailablePairsByTd(td.id(), 1, first.id())).thenReturn(List.of(pairs.getLast()));
        when(entries.addTournamentBoardEntryByTd(eq(td.id()), eq(1), any(), eq(first.id()), eq(second.id()))).thenThrow(conflict);
        UserSession session = handler().handle(message("/addtournamententrybytd"), client, td.id()).orElseThrow();
        assertFalse(session.handleMessage(message("1"), client));
        assertFalse(session.handleMessage(button(selectionButton(client, ":pair:" + pairs.getFirst().id())), client));
        assertFalse(session.handleMessage(button(selectionButton(client, ":pair:" + pairs.getLast().id())), client));
        assertFalse(session.handleMessage(button("pass"), client));
        assertFalse(session.handleMessage(button("ok"), client));
        return session;
    }

    private TournamentEntryConflictException conflict() {
        List<PairDto> pairs = tournaments.getAllPlayers(td.id()).pairs();
        var author = new UserDto(UUID.randomUUID(), null, "Пётр", "Петров", 5d);
        var entry = new BoardEntryDto(UUID.randomUUID(), new BoardDto(107, 1, "N", "-"), pairs.getFirst(), pairs.getLast(),
                author, "4S", "N", "CK", 0, 420);
        return new TournamentEntryConflictException(1, List.of(new TournamentEntryConflictDto(UUID.randomUUID(),
                entry.ns(), entry.ew(), entry)));
    }

    private String replacementButton(String action) {
        return mockingDetails(client).getInvocations().stream().map(call -> call.getArgument(0))
                .filter(EditMessageText.class::isInstance).map(EditMessageText.class::cast).toList().getLast()
                .getReplyMarkup().getKeyboard().stream().flatMap(List::stream).map(button -> button.getCallbackData())
                .filter(data -> data.endsWith(":replace:" + action)).findFirst().orElseThrow();
    }

    @Test
    public void playerWithoutDirectorTournamentCannotStartTheCommand() {
        when(tournaments.getTds(first.id())).thenThrow(new TournamentNotFoundException(first.id()));
        assertThrows(TournamentNotFoundException.class, () -> handler().handle(message("/addtournamententrybytd"), client, first.id()));
        verifyNoInteractions(entries, client);
    }

    private AddTournamentEntryByTdHandler handler() {
        return new AddTournamentEntryByTdHandler(entries, tournaments, options);
    }

    private Update select(UserDto user) {
        return button(selectionButton(client, ":user:" + user.id()));
    }

    private Update button(String input) {
        Update update = callback(input);
        ((Message) update.getCallbackQuery().getMessage()).setMessageId(123);
        return update;
    }

    private UserDto user(String username) { return new UserDto(UUID.randomUUID(), username, "Иван", "Иванов", 5d); }
}
