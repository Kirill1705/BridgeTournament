package thor.bridge_tournament.presentation.telegram;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.port.dto.board.BoardHandContextDto;
import thor.bridge_tournament.core.port.input.BoardDealService;
import thor.bridge_tournament.core.port.input.BoardMinimaxService;
import thor.bridge_tournament.presentation.telegram.handler.MinimaxHandler;
import thor.bridge_tournament.presentation.telegram.handler.MinimaxIdHandler;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.message;

public class MinimaxCommandsTests {
    private final BoardDealService deals = mock(BoardDealService.class);
    private final BoardMinimaxService calculations = mock(BoardMinimaxService.class);
    private final TelegramClient client = mock(TelegramClient.class);
    private final UUID author = UUID.randomUUID();
    private final UUID tournament = UUID.randomUUID();

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void playerAndDirectorEnterOnlyANumberAndTheRequestUsesTheCommandAuthorsUuid(boolean director) throws Exception {
        UserSession session = start(new BoardHandContextDto(tournament, "Тестовый турнир", director));
        assertNull(lastMessage().getReplyMarkup());
        assertTrue(lastMessage().getText().contains("Тестовый турнир"));
        assertEquals(director, lastMessage().getText().contains("турнир судьи"));
        assertFalse(session.handleMessage(message("0"), client));
        assertTrue(session.handleMessage(message("7"), client));
        assertTrue(lastMessage().getText().contains("придёт отдельно"));
        assertTrue(session.handleMessage(message("7"), client));
        verify(calculations, times(1)).calculate(author, tournament, 7);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void internalIdIsRequestedByDedicatedCommandOrWithoutATournament(boolean dedicatedCommand) throws Exception {
        UserSession session = dedicatedCommand
                ? new MinimaxIdHandler(calculations).handle(message("/minimaxid"), client, author).orElseThrow()
                : start(new BoardHandContextDto(null, null, false));
        assertTrue(lastMessage().getText().contains("внутренний ID"));
        assertNull(lastMessage().getReplyMarkup());
        if (dedicatedCommand) verifyNoInteractions(deals);
        assertTrue(session.handleMessage(message("47"), client));
        verify(calculations).calculate(author, 47);
        verify(calculations, never()).calculate(any(), any(), anyInt());
    }

    @Test
    public void incompleteDealDoesNotEndTheDialogueAndAnotherNumberCanBeEntered() throws Exception {
        UserSession session = start(new BoardHandContextDto(tournament, "Турнир", false));
        doThrow(new DomainValidationException("Заполните все четыре руки")).when(calculations).calculate(author, tournament, 7);
        assertThrows(DomainValidationException.class, () -> session.handleMessage(message("7"), client));
        assertTrue(session.handleMessage(message("8"), client));
        verify(calculations).calculate(author, tournament, 8);
    }

    private UserSession start(BoardHandContextDto context) throws Exception {
        when(deals.getHandContext(author)).thenReturn(context);
        return new MinimaxHandler(deals, calculations).handle(message("/minimax"), client, author).orElseThrow();
    }

    private SendMessage lastMessage() {
        return mockingDetails(client).getInvocations().stream().map(call -> call.getArgument(0))
                .filter(SendMessage.class::isInstance).map(SendMessage.class::cast).reduce((first, second) -> second).orElseThrow();
    }
}
