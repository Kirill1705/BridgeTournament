package thor.bridge_tournament.presentation.telegram;

import thor.bridge_tournament.core.port.dto.UserTournamentContextDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentContextDto;
import thor.bridge_tournament.presentation.telegram.handler.TournamentCommandMenus;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.telegram.telegrambots.client.okhttp.OkHttpTelegramClient;
import org.telegram.telegrambots.meta.api.methods.send.SendDocument;
import org.telegram.telegrambots.meta.api.methods.botapimethods.BotApiMethod;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageText;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedConstruction;
import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.domain.board.PairSide;
import thor.bridge_tournament.core.port.dto.tournament.TournamentEntryContextDto;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.board.PairBoardResult;
import thor.bridge_tournament.core.port.dto.board.RawBoardEntry;
import thor.bridge_tournament.core.port.dto.movement.PairMovementEntryDto;
import thor.bridge_tournament.core.port.dto.movement.PairMovementNextRoundInfo;
import thor.bridge_tournament.core.port.input.MovementService;
import thor.bridge_tournament.core.port.input.BoardEntryService;
import thor.bridge_tournament.core.port.input.TournamentBoardEntryService;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.input.TournamentEntryOptionsService;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.presentation.html.HtmlProtocolCreator;
import thor.bridge_tournament.presentation.telegram.exception.ExceptionHandler;
import thor.bridge_tournament.presentation.telegram.handler.AddTournamentEntryHandler;
import thor.bridge_tournament.presentation.telegram.handler.AddEntryOutsideMovementHandler;
import thor.bridge_tournament.presentation.telegram.handler.AddEntryHandler;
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

public class TournamentBoardEntryCommandsTests {
    @Test
    public void draftSaveShowsOnlyEntryDetailsAndRawScoreWithoutButtonsOrProtocol() throws Exception {
        var entry = new thor.bridge_tournament.core.port.dto.board.BoardEntryDto(UUID.randomUUID(),
                new thor.bridge_tournament.core.port.dto.board.BoardDto(107, 7, "N", "-"), null, null,
                new UserDto(playerId, null, "Анна", "Иванова", 5d), "pass", null, null, 0, 0,
                thor.bridge_tournament.core.domain.board.BoardEntryStatus.DRAFT, 1);
        when(entries.addTournamentBoardEntryForPlayer(eq(playerId), eq(7), any(), isNull()))
                .thenReturn(new PairBoardResult(entry.id(), "IMP", 0, 0, Map.of(), entry));
        UserSession session = startSession();
        assertFalse(session.handleMessage(message("7"), client));
        assertFalse(session.handleMessage(button("pass"), client));
        clearInvocations(client);
        assertTrue(session.handleMessage(button("ok"), client));
        ArgumentCaptor<EditMessageText> edit = org.mockito.ArgumentCaptor.forClass(EditMessageText.class);
        verify(client).execute(edit.capture());
        assertTrue(edit.getValue().getText().contains("Очки (NS): 0"));
        assertNull(edit.getValue().getReplyMarkup());
        verify(client, never()).execute(any(SendDocument.class));
        verifyNoInteractions(protocols);
    }

    private static final int INPUT_MESSAGE_ID = 123;

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void deferredBoardCanBeSelectedByButtonOrNumberThenUsesNormalEntryWizard(boolean button) throws Exception {
        var pair = new PairDto(UUID.randomUUID(), new UserDto(UUID.randomUUID(), null, "Анна", "Иванова", 5d),
                new UserDto(UUID.randomUUID(), null, "Пётр", "Петров", 5d));
        when(movements.getMovementNextRound(playerId)).thenReturn(new PairMovementNextRoundInfo(null, List.of(7),
                List.of(new PairMovementEntryDto(1, pair, 2, List.of(7), PairSide.NS))));
        UserSession session = startSession();
        assertTrue(lastEditorMessage().text().contains("снятую сдачу"));
        assertFalse(session.handleMessage(message("8"), client));
        assertFalse(session.handleMessage(callback("old:board:7"), client));
        Update choice = button ? callback(TournamentCommandsTests.selectionButton(client, ":board:7")) : message("7");
        assertFalse(session.handleMessage(choice, client));
        assertTrue(buttons().contains("SPADES"));
        assertFalse(session.handleMessage(button("pass"), client));
        assertTrue(session.handleMessage(button("ok"), client));
        verify(entries).addTournamentBoardEntryForPlayer(playerId, 7, new RawBoardEntry("pass", null, null, 0), null);
    }

    @Test
    public void regularMovementBoardButtonsShowOnlyAvailableBoardsAndRecheckAfterTheScheduleChanges() throws Exception {
        UserSession session = startSession();
        String seven = TournamentCommandsTests.selectionButton(client, ":board:7");
        assertTrue(lastEditorMessage().text().contains("Тур 2, стол 4."));
        assertTrue(lastEditorMessage().text().contains("Выберите сдачу кнопкой"));
        assertTrue(buttons().stream().anyMatch(value -> value.endsWith(":board:8")));
        assertFalse(session.handleMessage(callback(seven.replace(":board:7", ":board:9")), client));
        when(movements.getMovementNextRound(playerId)).thenReturn(new PairMovementNextRoundInfo(
                new PairMovementEntryDto(2, null, 3, List.of(7, 8), PairSide.NS), List.of(8)));
        assertFalse(session.handleMessage(callback(seven), client));
        assertFalse(buttons().stream().anyMatch(value -> value.endsWith(":board:7")));
        assertFalse(session.handleMessage(callback(TournamentCommandsTests.selectionButton(client, ":board:8")), client));
        assertTrue(buttons().contains("SPADES"));
        assertFalse(session.handleMessage(button("pass"), client));
        verifyNoInteractions(entries);
        when(entries.addTournamentBoardEntryForPlayer(eq(playerId), eq(8), any(), isNull()))
                .thenReturn(new PairBoardResult(UUID.randomUUID(), "IMP", 0, 0, Map.of()));
        assertTrue(session.handleMessage(button("ok"), client));
        verify(entries).addTournamentBoardEntryForPlayer(playerId, 8, new RawBoardEntry("pass", null, null, 0), null);
    }
    private final UUID playerId = UUID.randomUUID();
    private final TournamentBoardEntryService entries = mock(TournamentBoardEntryService.class);
    private final TournamentEntryOptionsService options = mock(TournamentEntryOptionsService.class);
    private final MovementService movements = mock(MovementService.class);
    private final TournamentService tournaments = mock(TournamentService.class);
    private final HtmlProtocolCreator protocols = mock(HtmlProtocolCreator.class);
    private final UserIdentityService identities = mock(UserIdentityService.class);
    private final TelegramClient client = mock(TelegramClient.class);
    @TempDir
    private Path tempDir;

    @BeforeEach
    public void defaults() throws Exception {
        stubMessages(client);
        when(identities.resolve(new ExternalIdentity(IdentityProvider.TELEGRAM, "5000000001"), null))
                .thenReturn(Optional.of(playerId));
        when(tournaments.getBoardEntryContext(playerId)).thenReturn(new TournamentEntryContextDto(true, List.of()));
        when(movements.getMovementNextRound(playerId)).thenReturn(new PairMovementNextRoundInfo(
                new PairMovementEntryDto(2, null, 3, List.of(7, 8), PairSide.NS), List.of(7, 8)));
        when(protocols.create(anyMap(), anyString())).thenAnswer(invocation ->
                Files.createTempFile(tempDir, "protocol-", ".html").toFile());
        when(entries.addTournamentBoardEntryForPlayer(eq(playerId), eq(7), any(), isNull()))
                .thenReturn(new PairBoardResult(UUID.randomUUID(), "IMP", 450, 0, Map.of()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"IMP", "MP"})
    public void fullWizardKeepsCommandAuthorsUuidAndSavesOnlyAfterConfirmation(String countType) throws Exception {
        when(entries.addTournamentBoardEntryForPlayer(eq(playerId), eq(7), any(), isNull()))
                .thenReturn(new PairBoardResult(UUID.randomUUID(), countType, 450, 50, Map.of()));
        UserSession session = startSession();

        assertFalse(session.handleMessage(message("7"), client));
        assertTrue(lastEditorMessage().text().contains("Выберите кнопками уровень и масть контракта"));
        assertTrue(buttons().containsAll(List.of("SPADES", "4", "N")));
        verifyNoInteractions(entries);
        for (String input : List.of("4", "SPADES", "N", "CLUBS", "K", "+", "1")) {
            assertFalse(session.handleMessage(button(input), client));
            verifyNoInteractions(entries);
        }
        assertTrue(buttons().contains("ok"));
        assertTrue(session.handleMessage(button("ok"), client));

        verify(identities).resolve(new ExternalIdentity(IdentityProvider.TELEGRAM, "5000000001"), null);
        verify(entries).addTournamentBoardEntryForPlayer(playerId, 7, new RawBoardEntry("4S", "N", "CK", 1), null);
        verifyNoInteractions(protocols);
        verify(client, never()).execute(any(SendDocument.class));
    }

    @Test
    public void invalidOrOtherRoundsBoardCannotSaveAndCanBeCorrected() throws Exception {
        UserSession session = startSession();
        for (String input : List.of("abc", "0", "-1", "99999999999999999", "99")) {
            assertFalse(session.handleMessage(message(input), client));
        }
        assertFalse(session.handleMessage(message("7"), client));
        assertTrue(buttons().contains("SPADES"));
        verifyNoInteractions(entries);
    }

    @ParameterizedTest
    @EnumSource(PairSide.class)
    public void freeTournamentWizardAsksBoardBeforeSideAndOpponentAndUsesSharedContractWizard(PairSide side) throws Exception {
        var opponent = new UserDto(UUID.randomUUID(), "opponent", "Игрок", "Оппонент", 5d);
        when(tournaments.getBoardEntryContext(playerId)).thenReturn(new TournamentEntryContextDto(false, List.of(opponent)));
        var pair = new PairDto(UUID.randomUUID(), opponent, new UserDto(UUID.randomUUID(), "partner", "Пётр", "Петров", 5d));
        when(options.getAvailableOpponents(playerId, 7)).thenReturn(List.of(pair));
        when(entries.addTournamentBoardEntryForPlayer(eq(playerId), eq(7), any(), eq(opponent.id()), eq(side)))
                .thenReturn(new PairBoardResult(UUID.randomUUID(), "MP", 420, 50, Map.of()));
        UserSession session = startSession();
        assertFalse(session.handleMessage(message("7"), client));
        verify(options).getAvailableOpponents(playerId, 7);
        assertFalse(session.handleMessage(button("old:side:NS"), client));
        assertFalse(session.handleMessage(button(TournamentCommandsTests.selectionButton(client, ":side:" + side)), client));
        assertFalse(session.handleMessage(button(TournamentCommandsTests.selectionButton(client, ":pair:" + pair.id())), client));
        assertTrue(lastEditorMessage().text().contains("Ваша пара: " + side));
        verifyNoInteractions(entries, movements);
        assertFalse(session.handleMessage(button("pass"), client));
        assertTrue(session.handleMessage(button("ok"), client));
        verify(entries).addTournamentBoardEntryForPlayer(playerId, 7, new RawBoardEntry("pass", null, null, 0), opponent.id(), side);
        verify(tournaments, times(1)).getBoardEntryContext(playerId);
    }

    @Test
    public void freeTournamentWithoutAnotherPairDoesNotStartEmptyDialog() throws Exception {
        when(tournaments.getBoardEntryContext(playerId)).thenReturn(new TournamentEntryContextDto(false, List.of()));
        UserSession menu = dispatcher().handle(message("/boards"), client, "boards").orElseThrow();
        assertTrue(menu.handleMessage(menuAction(client, "addtournamententry"), client));
        verifyNoInteractions(entries, movements);
    }

    @Test
    public void outsideMovementUsesTheFreeWizardAndTheScheduleCheckedEntryPoint() throws Exception {
        UserDto opponent = new UserDto(UUID.randomUUID(), null, "Игрок", "Оппонент", 5d);
        PairDto pair = new PairDto(UUID.randomUUID(), opponent, new UserDto(UUID.randomUUID(), null, "Игрок", "Партнёр", 5d));
        when(tournaments.getOutsideMovementEntryContext(playerId)).thenReturn(new TournamentEntryContextDto(false, List.of(opponent)));
        when(options.getAvailableOpponentsOutsideMovement(playerId, 7)).thenReturn(List.of(pair));
        when(entries.addTournamentBoardEntryOutsideMovement(eq(playerId), eq(7), any(), eq(opponent.id()), eq(PairSide.NS)))
                .thenReturn(new PairBoardResult(UUID.randomUUID(), "MP", 0, 50, Map.of()));
        AddEntryOutsideMovementHandler handler = new AddEntryOutsideMovementHandler(entries, tournaments, options);
        assertEquals("addentryoutside", handler.getName());
        UserSession session = handler.handle(message("/addentryoutside"), client, playerId).orElseThrow();
        assertFalse(session.handleMessage(message("6"), client));
        assertFalse(session.handleMessage(message("7"), client));
        assertFalse(session.handleMessage(button(TournamentCommandsTests.selectionButton(client, ":side:NS")), client));
        assertFalse(session.handleMessage(button(TournamentCommandsTests.selectionButton(client, ":pair:" + pair.id())), client));
        assertFalse(session.handleMessage(button("pass"), client));
        assertTrue(session.handleMessage(button("ok"), client));
        verify(entries).addTournamentBoardEntryOutsideMovement(playerId, 7, new RawBoardEntry("pass", null, null, 0), opponent.id(), PairSide.NS);
        verifyNoInteractions(movements);
    }

    @ParameterizedTest
    @ValueSource(strings = {"IMP", "MP"})
    public void standaloneEntryAlsoShowsButtonsImmediatelyAndReusesTheWholeWizard(String countType) throws Exception {
        BoardEntryService standalone = mock(BoardEntryService.class);
        var result = new PairBoardResult(UUID.randomUUID(), countType, 420, 50, Map.of());
        when(standalone.addBoardEntryImps(eq(playerId), eq(107), any(), eq(0d))).thenReturn(result);
        when(standalone.addBoardEntryMp(eq(playerId), eq(107), any())).thenReturn(result);
        ExternalIdentity identity = new ExternalIdentity(IdentityProvider.TELEGRAM, "5000000001");
        TournamentContextDto tournament = new TournamentContextDto(UUID.randomUUID(), TournamentStatus.STARTED, true);
        when(identities.getTournamentContexts(any())).thenReturn(Map.of(identity, new UserTournamentContextDto(playerId, tournament, null)));
        MainCommandHandler dispatcher = dispatcherForMenu(identities, true, TournamentCommandMenus::boardsMenu,
                new AddEntryHandler(standalone), new AddTournamentEntryHandler(entries, movements, tournaments, options));
        UserSession session = dispatcher.handle(message("/boards"), client, "boards").orElseThrow();
        assertFalse(session.handleMessage(menuAction(client, "id"), client));
        assertFalse(TournamentCommandsTests.selectionButtons(client).stream()
                .anyMatch(button -> button.getCallbackData().endsWith(":addtournamententry")));
        assertFalse(session.handleMessage(menuAction(client, "addentry"), client));
        assertThrows(thor.bridge_tournament.presentation.telegram.exception.CommandNotFoundException.class,
                () -> dispatcher.handle(message("/addentry"), client, "addentry"));
        String countButton = TournamentCommandsTests.selectionButton(client, ":count:" + countType);
        assertFalse(session.handleMessage(callback("old:count:" + countType), client));
        assertFalse(session.handleMessage(callback(countButton), client));
        assertFalse(session.handleMessage(callback(countButton), client));
        assertFalse(session.handleMessage(message("107"), client));
        verify(client, never()).execute(any(EditMessageText.class));
        assertTrue(buttons().contains("SPADES"));
        verifyNoInteractions(standalone);
        for (String input : List.of("4", "SPADES", "N", "CLUBS", "K", "=")) {
            assertFalse(session.handleMessage(button(input), client));
        }
        verifyNoInteractions(standalone);
        assertTrue(session.handleMessage(button("ok"), client));
        var raw = new RawBoardEntry("4S", "N", "CK", 0);
        if (countType.equals("IMP")) {
            verify(standalone).addBoardEntryImps(playerId, 107, raw, 0d);
            verify(standalone, never()).addBoardEntryMp(any(), anyInt(), any());
        } else {
            verify(standalone).addBoardEntryMp(playerId, 107, raw);
            verify(standalone, never()).addBoardEntryImps(any(), anyInt(), any(), anyDouble());
        }
    }

    @Test
    public void failureToSendContractKeyboardKeepsSessionAndCanBeRetriedWithoutSaving() throws Exception {
        UserSession session = startSession();
        doThrow(new TelegramApiException("Send failed")).doAnswer(invocation -> {
            Message sent = message("input").getMessage();
            sent.setMessageId(INPUT_MESSAGE_ID);
            return sent;
        }).when(client).execute(argThat((BotApiMethod<?> request) -> request instanceof SendMessage sent
                && sent.getReplyMarkup() instanceof InlineKeyboardMarkup));
        assertFalse(session.handleMessage(message("7"), client));
        verifyNoInteractions(entries);
        assertFalse(session.handleMessage(message("повтор"), client));
        assertTrue(buttons().contains("SPADES"));
        assertFalse(session.handleMessage(button("pass"), client));
        assertTrue(session.handleMessage(button("ok"), client));
        verify(entries).addTournamentBoardEntryForPlayer(playerId, 7, new RawBoardEntry("pass", null, null, 0), null);
    }

    @Test
    public void passAlsoRequiresConfirmationAndBackReturnsToContractSelection() throws Exception {
        UserSession session = startSession();
        assertFalse(session.handleMessage(message("7"), client));
        assertFalse(session.handleMessage(button("pass"), client));
        assertFalse(session.handleMessage(button("back"), client));
        assertTrue(buttons().contains("SPADES"));
        assertFalse(session.handleMessage(button("pass"), client));
        verifyNoInteractions(entries);
        assertTrue(session.handleMessage(button("ok"), client));
        verify(entries).addTournamentBoardEntryForPlayer(playerId, 7, new RawBoardEntry("pass", null, null, 0), null);
    }

    @Test
    public void staleConfirmationAndForeignUsersInputCannotAdvanceOwnersSession() throws Exception {
        UserSession session = startSession();
        assertFalse(session.handleMessage(message("7"), client));
        for (String input : List.of("4", "SPADES", "N", "CLUBS", "K", "=")) {
            assertFalse(session.handleMessage(button(input), client));
        }
        Update stale = button("ok");
        ((Message) stale.getCallbackQuery().getMessage()).setMessageId(INPUT_MESSAGE_ID - 1);
        assertFalse(session.handleMessage(stale, client));
        Update foreign = button("ok");
        foreign.getCallbackQuery().setFrom(new User(5_000_000_002L, "Another player", false));
        assertFalse(session.handleMessage(foreign, client));
        verifyNoInteractions(entries);
        assertTrue(session.handleMessage(button("ok"), client));
        verify(entries).addTournamentBoardEntryForPlayer(playerId, 7, new RawBoardEntry("4S", "N", "CK", 0), null);
    }

    @Test
    public void telegramDeliveryRetryDoesNotSaveTheResultAgain() throws Exception {
        UserSession session = startSession();
        assertFalse(session.handleMessage(message("7"), client));
        assertFalse(session.handleMessage(button("pass"), client));
        when(client.execute(any(EditMessageText.class))).thenThrow(new TelegramApiException("Edit failed"))
                .thenReturn(message("protocol").getMessage());
        assertFalse(session.handleMessage(button("ok"), client));
        assertTrue(session.handleMessage(button("ok"), client));
        verify(entries, times(1)).addTournamentBoardEntryForPlayer(playerId, 7, new RawBoardEntry("pass", null, null, 0), null);
    }

    @Test
    public void botKeepsWizardAfterBoardNumberAndRoutesSharedChatInputByTelegramSender() throws Exception {
        try (MockedConstruction<OkHttpTelegramClient> clients = mockConstruction(OkHttpTelegramClient.class, (mock, context) -> stubMessages(mock))) {
            var bot = new TelegramBotMainClass("test-token", dispatcher(), new ExceptionHandler(), mock(TelegramCommandMenu.class));
            bot.consume(message("/boards"));
            bot.consume(menuAction(clients.constructed().getFirst(), "addtournamententry"));
            bot.consume(message("7"));
            Update foreign = button("pass");
            foreign.getCallbackQuery().setFrom(new User(5_000_000_002L, "Another player", false));
            bot.consume(foreign);
            verifyNoInteractions(entries);
            bot.consume(button("pass"));
            bot.consume(button("ok"));
            verify(entries).addTournamentBoardEntryForPlayer(playerId, 7, new RawBoardEntry("pass", null, null, 0), null);
            verify(clients.constructed().getFirst(), never()).execute(any(SendDocument.class));
        }
    }

    private MainCommandHandler dispatcher() {
        ExternalIdentity identity = new ExternalIdentity(IdentityProvider.TELEGRAM, "5000000001");
        UserTournamentContextDto context = new UserTournamentContextDto(playerId,
                new TournamentContextDto(UUID.randomUUID(), TournamentStatus.STARTED, true), null);
        when(identities.getTournamentContexts(any())).thenReturn(Map.of(identity, context));
        return dispatcherForMenu(identities, TournamentCommandMenus::boardsMenu,
                new AddTournamentEntryHandler(entries, movements, tournaments, options));
    }

    private UserSession startSession() throws Exception {
        UserSession session = dispatcher().handle(message("/boards"), client, "boards").orElseThrow();
        assertFalse(session.handleMessage(menuAction(client, "addtournamententry"), client));
        return session;
    }

    private void stubMessages(TelegramClient client) throws Exception {
        when(client.execute(any(SendMessage.class))).thenAnswer(invocation -> {
            Message sent = message("input").getMessage();
            sent.setMessageId(INPUT_MESSAGE_ID);
            sent.setFrom(new User(999L, "Bot", true));
            return sent;
        });
    }

    private Update button(String data) {
        Update update = callback(data);
        ((Message) update.getCallbackQuery().getMessage()).setMessageId(INPUT_MESSAGE_ID);
        ((Message) update.getCallbackQuery().getMessage()).setFrom(new User(999L, "Bot", true));
        return update;
    }

    private List<String> buttons() {
        TournamentBoardEntryCommandsTests.InputPrompt last = lastEditorMessage();
        return last.keyboard().getKeyboard().stream().flatMap(List::stream)
                .map(button -> button.getCallbackData()).toList();
    }

    private InputPrompt lastEditorMessage() {
        return mockingDetails(client).getInvocations().stream().map(invocation -> invocation.getArgument(0))
                .filter(request -> request instanceof EditMessageText
                        || request instanceof SendMessage sent && sent.getReplyMarkup() instanceof InlineKeyboardMarkup)
                .map(request -> request instanceof EditMessageText edited
                        ? new InputPrompt(edited.getText(), edited.getReplyMarkup())
                        : new InputPrompt(((SendMessage) request).getText(), (InlineKeyboardMarkup) ((SendMessage) request).getReplyMarkup()))
                .toList().getLast();
    }

    private record InputPrompt(String text, InlineKeyboardMarkup keyboard) {}
}
