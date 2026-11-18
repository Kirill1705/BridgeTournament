package thor.bridge_tournament.presentation.telegram;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.domain.board.Direction;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.exception.HandOverwriteConfirmationRequiredException;
import thor.bridge_tournament.core.port.dto.board.BoardHandContextDto;
import thor.bridge_tournament.core.port.dto.board.BoardHandResultDto;
import thor.bridge_tournament.core.port.input.BoardDealService;
import thor.bridge_tournament.presentation.telegram.handler.HandHandler;
import thor.bridge_tournament.presentation.telegram.handler.HandIdHandler;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.callback;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.message;

public class HandCommandsTests {
    private static final String HAND = "AT64..J9854.KQJ6";
    private final BoardDealService service = mock(BoardDealService.class);
    private final TelegramClient client = mock(TelegramClient.class);
    private final UUID user = UUID.randomUUID();
    private final UUID tournament = UUID.randomUUID();

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void dialogueShowsContextThenSidesAndExamplesAndSavesWithAuthorsUuid(boolean directorFallback) throws Exception {
        UserSession session = start(directorFallback);
        assertNull(lastMessage().getReplyMarkup());
        assertTrue(lastMessage().getText().contains("Турнир для теста"));
        assertEquals(directorFallback, lastMessage().getText().contains("турнир судьи"));
        assertFalse(session.handleMessage(message("0"), client));
        assertNull(lastMessage().getReplyMarkup());
        assertFalse(session.handleMessage(message("1"), client));
        InlineKeyboardMarkup sides = (InlineKeyboardMarkup) lastMessage().getReplyMarkup();
        assertEquals(java.util.List.of("N", "E", "S", "W"), sides.getKeyboard().getFirst().stream().map(button -> button.getText()).toList());
        String north = button(0);
        Update otherUser = callback(north);
        otherUser.getCallbackQuery().setFrom(new User(42L, "Другой", false));
        assertFalse(session.handleMessage(otherUser, client));
        Update otherChat = callback(north);
        otherChat.getCallbackQuery().getMessage().getChat().setId(101L);
        assertFalse(session.handleMessage(otherChat, client));
        assertFalse(session.handleMessage(callback("old:N"), client));
        assertFalse(session.handleMessage(message("N"), client));
        assertFalse(session.handleMessage(callback(north), client));
        assertTrue(lastMessage().getText().contains("AK54.QJT5.65.KJ2"));
        assertTrue(lastMessage().getText().contains(HAND));
        assertFalse(session.handleMessage(callback(north), client));
        assertTrue(session.handleMessage(message(HAND), client));
        assertTrue(session.handleMessage(message(HAND), client));
        verify(service, times(1)).setHand(user, tournament, 1, Direction.N, HAND, null);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void overwriteRequiresExplicitConfirmationAndStaleButtonsCannotOverwriteAgain(boolean accept) throws Exception {
        UserSession session = start(false);
        session.handleMessage(message("1"), client);
        when(service.getHandForEntry(user, tournament, 1, Direction.N)).thenReturn("old-hand");
        session.handleMessage(callback(button(0)), client);
        assertTrue(lastMessage().getText().contains("old-hand"));
        assertFalse(lastMessage().getText().contains("Введите 13 карт"));
        String yes = button(0);
        String no = button(1);
        assertFalse(session.handleMessage(message(HAND), client));
        assertFalse(session.handleMessage(message("да"), client));
        assertFalse(session.handleMessage(callback("old:yes"), client));
        verify(service, never()).setHand(any(), any(), anyInt(), any(), any(), any());
        if (accept) {
            doThrow(new HandOverwriteConfirmationRequiredException("newer-hand"))
                    .when(service).setHand(user, tournament, 1, Direction.N, HAND, "old-hand");
            assertFalse(session.handleMessage(callback(yes), client));
            assertTrue(lastMessage().getText().contains("Введите 13 карт"));
            assertFalse(session.handleMessage(message(HAND), client));
            String newYes = button(0);
            assertNotEquals(yes, newYes);
            assertFalse(session.handleMessage(callback(yes), client));
            assertFalse(session.handleMessage(callback(newYes), client));
            assertTrue(session.handleMessage(message(HAND), client));
            verify(service, times(1)).setHand(user, tournament, 1, Direction.N, HAND, "newer-hand");
        } else {
            assertTrue(session.handleMessage(callback(no), client));
            verify(service, never()).setHand(any(), any(), anyInt(), any(), any(), any());
            assertTrue(lastMessage().getText().contains("отменена"));
        }
    }

    @Test
    public void automaticallyCompletedFourthHandIsReportedFromTheSaveResultWithoutAnotherRead() throws Exception {
        UserSession session = start(false);
        session.handleMessage(message("1"), client);
        session.handleMessage(callback(button(0)), client);
        when(service.setHand(user, tournament, 1, Direction.N, HAND, null))
                .thenReturn(new BoardHandResultDto(Direction.W, ".AKQJT98765432.."));
        assertTrue(session.handleMessage(message(HAND), client));
        assertTrue(lastMessage().getText().contains("Рука W автоматически восстановлена"));
        assertFalse(lastMessage().getText().contains(".AKQJT98765432.."));
        verify(service, times(1)).getHandForEntry(user, tournament, 1, Direction.N);
    }

    @Test
    public void invalidHandCanBeRetried() throws Exception {
        UserSession session = start(false);
        session.handleMessage(message("1"), client);
        session.handleMessage(callback(button(1)), client);
        doThrow(new DomainValidationException("13 карт"))
                .when(service).setHand(user, tournament, 1, Direction.E, "bad", null);
        assertThrows(DomainValidationException.class, () -> session.handleMessage(message("bad"), client));
        assertTrue(session.handleMessage(message(HAND), client));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void internalIdWorksThroughDedicatedCommandOrWithoutATournamentAndPreservesOverwriteConfirmation(boolean dedicatedCommand) throws Exception {
        when(service.getHandContext(user)).thenReturn(new BoardHandContextDto(null, null, false));
        UserSession session = dedicatedCommand
                ? new HandIdHandler(service).handle(message("/handid"), client, user).orElseThrow()
                : new HandHandler(service).handle(message("/hand"), client, user).orElseThrow();
        assertTrue(lastMessage().getText().contains("внутренний ID"));
        assertNull(lastMessage().getReplyMarkup());
        if (dedicatedCommand) verify(service, never()).getHandContext(any());
        assertFalse(session.handleMessage(message("bad"), client));
        when(service.getHandForEntry(user, 47, Direction.N)).thenReturn("old-hand");
        when(service.setHand(user, 47, Direction.N, HAND, "old-hand")).thenReturn(new BoardHandResultDto(null, null));
        session.handleMessage(message("47"), client);
        session.handleMessage(callback(button(0)), client);
        assertTrue(lastMessage().getText().contains("old-hand"));
        session.handleMessage(callback(button(0)), client);
        assertTrue(session.handleMessage(message(HAND), client));
        verify(service).setHand(user, 47, Direction.N, HAND, "old-hand");
        verify(service, never()).setHand(any(), any(), anyInt(), any(), any(), any());
    }

    private UserSession start(boolean directorFallback) throws Exception {
        when(service.getHandContext(user)).thenReturn(new BoardHandContextDto(tournament, "Турнир для теста", directorFallback));
        when(service.setHand(any(), any(), anyInt(), any(), any(), any())).thenReturn(new BoardHandResultDto(null, null));
        return new HandHandler(service).handle(message("/hand"), client, user).orElseThrow();
    }

    private String button(int index) {
        return ((InlineKeyboardMarkup) lastMessage().getReplyMarkup()).getKeyboard().getFirst().get(index).getCallbackData();
    }

    private SendMessage lastMessage() {
        return mockingDetails(client).getInvocations().stream().map(call -> call.getArgument(0))
                .filter(SendMessage.class::isInstance).map(SendMessage.class::cast).reduce((first, second) -> second).orElseThrow();
    }
}
