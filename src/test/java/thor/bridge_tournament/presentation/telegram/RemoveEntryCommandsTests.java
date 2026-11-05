package thor.bridge_tournament.presentation.telegram;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.domain.board.BoardEntryStatus;
import thor.bridge_tournament.core.exception.BoardWithdrawalConfirmationRequiredException;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.input.MovementService;
import thor.bridge_tournament.presentation.telegram.handler.RemoveEntryHandler;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.*;

public class RemoveEntryCommandsTests {
    private final MovementService movements = mock(MovementService.class);
    private final TelegramClient client = mock(TelegramClient.class);
    private final UUID td = UUID.randomUUID();
    private final PairDto pair = new PairDto(UUID.randomUUID(), user("player"), user("partner"));

    @ParameterizedTest
    @ValueSource(strings = {"button", "@player", "Иванов"})
    public void choosesPairByButtonUsernameOrSurnameAndDefersUnplayedBoard(String input) throws Exception {
        when(movements.getPairsForWithdrawal(td)).thenReturn(List.of(pair));
        UserSession session = new RemoveEntryHandler(movements).handle(message("/removeentry"), client, td).orElseThrow();
        if (!input.equals("button")) assertFalse(session.handleMessage(message(input), client));
        if (!input.startsWith("@")) assertFalse(session.handleMessage(callback(selectionButton(client, ":pair:" + pair.id())), client));
        for (String invalid : List.of("wrong", "0", "-1")) assertFalse(session.handleMessage(message(invalid), client));
        verify(movements, never()).withdrawBoard(any(), any(), anyInt(), any());
        assertTrue(session.handleMessage(message("2"), client));
        verify(movements).withdrawBoard(td, pair.firstPlayer().id(), 2, null);
        assertTrue(lastText().contains("доиграть после остальных сдач"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void savedEntryRequiresYesAndIgnoresOtherUsersAndStaleConfirmationButtons(boolean confirm) throws Exception {
        var entry = new BoardEntryDto(UUID.randomUUID(), new BoardDto(101, 1, "N", "-"), pair,
                new PairDto(UUID.randomUUID(), user("opponent"), user("other")), user("writer"),
                "pass", null, null, 0, 0, BoardEntryStatus.APPROVED, 1);
        when(movements.getPairsForWithdrawal(td)).thenReturn(List.of(pair));
        when(movements.withdrawBoard(td, pair.firstPlayer().id(), 1, null))
                .thenThrow(new BoardWithdrawalConfirmationRequiredException(entry));
        when(movements.withdrawBoard(td, pair.firstPlayer().id(), 1, entry)).thenReturn(true);
        UserSession session = new RemoveEntryHandler(movements).handle(message("/removeentry"), client, td).orElseThrow();
        assertFalse(session.handleMessage(callback(selectionButton(client, ":pair:" + pair.id())), client));
        assertFalse(session.handleMessage(message("1"), client));
        String yes = selectionButton(client, ":withdraw:yes");
        String no = selectionButton(client, ":withdraw:no");
        assertTrue(lastText().contains("Для доигрывания она больше предлагаться не будет"));
        Update other = callback(yes);
        other.getCallbackQuery().setFrom(new User(999L, "Другой", false));
        assertFalse(session.handleMessage(other, client));
        assertFalse(session.handleMessage(callback("old:withdraw:yes"), client));
        verify(movements, never()).withdrawBoard(td, pair.firstPlayer().id(), 1, entry);
        assertTrue(session.handleMessage(callback(confirm ? yes : no), client));
        if (confirm) {
            verify(movements).withdrawBoard(td, pair.firstPlayer().id(), 1, entry);
            assertTrue(lastText().contains("не будет предлагаться для доигрывания"));
        } else {
            verify(movements, never()).withdrawBoard(td, pair.firstPlayer().id(), 1, entry);
            assertEquals("Действие отменено.", lastText());
        }
        assertTrue(session.handleMessage(callback(yes), client));
        verify(movements, times(confirm ? 1 : 0)).withdrawBoard(td, pair.firstPlayer().id(), 1, entry);
    }

    @Test
    public void commandValidatesScopeBeforeStartingDialog() {
        when(movements.getPairsForWithdrawal(td)).thenThrow(new thor.bridge_tournament.core.exception.DomainValidationException("Недоступно"));
        assertThrows(thor.bridge_tournament.core.exception.DomainValidationException.class,
                () -> new RemoveEntryHandler(movements).handle(message("/removeentry"), client, td));
        verifyNoInteractions(client);
    }

    private UserDto user(String username) { return new UserDto(UUID.randomUUID(), username, "Иван", "Иванов", 5d); }

    private String lastText() {
        return mockingDetails(client).getInvocations().stream().map(call -> call.getArgument(0))
                .filter(SendMessage.class::isInstance).map(SendMessage.class::cast).toList().getLast().getText();
    }
}
