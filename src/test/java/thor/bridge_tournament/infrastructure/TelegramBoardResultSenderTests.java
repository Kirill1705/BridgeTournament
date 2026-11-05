package thor.bridge_tournament.infrastructure;

import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import org.mockito.ArgumentCaptor;
import thor.bridge_tournament.core.exception.BoardResultDeliveryException;
import thor.bridge_tournament.core.port.dto.board.PairBoardResult;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.presentation.telegram.BoardResultMessages;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

public class TelegramBoardResultSenderTests {
    private enum Delivery { PROTOCOL, CONFIRMATION, FULL, REJECTION, MESSAGE }

    private final UUID recipient = UUID.randomUUID();
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final TelegramClient client = mock(TelegramClient.class);
    private final BoardResultMessages messages = mock(BoardResultMessages.class);
    private final TelegramBoardResultSender sender = new TelegramBoardResultSender(jdbc, client, messages);
    private final PairBoardResult result = new PairBoardResult(UUID.randomUUID(), "IMP", 420, 6d, Map.of());

    @BeforeEach
    public void defaults() {
        when(jdbc.queryForList(anyString(), eq(String.class), eq(recipient))).thenReturn(List.of("5000000001"));
    }

    @ParameterizedTest
    @EnumSource(Delivery.class)
    public void resolvesRecipientOnceAndDelegatesExactlyTheRequestedMessageVariant(Delivery delivery) throws Exception {
        switch (delivery) {
            case PROTOCOL -> {
                sender.sendProtocol(recipient, result, true);
                verify(messages).sendProtocol(client, 5_000_000_001L, result, recipient, true);
            }
            case CONFIRMATION -> {
                sender.requestConfirmation(recipient, result);
                verify(messages).requestConfirmation(client, 5_000_000_001L, result);
            }
            case FULL -> {
                sender.sendFullResult(recipient, result);
                verify(messages).sendFullResult(client, 5_000_000_001L, result, recipient, false);
            }
            case REJECTION -> {
                BoardEntryDto entry = mock(thor.bridge_tournament.core.port.dto.board.BoardEntryDto.class);
                sender.sendRejection(recipient, entry);
                verify(messages).sendRejection(client, 5_000_000_001L, entry);
            }
            case MESSAGE -> {
                sender.sendMessage(recipient, "Турнир начался");
                ArgumentCaptor<SendMessage> sent = org.mockito.ArgumentCaptor.forClass(SendMessage.class);
                verify(client).execute(sent.capture());
                assertEquals("5000000001", sent.getValue().getChatId());
                assertEquals("Турнир начался", sent.getValue().getText());
                assertNull(sent.getValue().getReplyMarkup());
            }
        }
        verifyNoMoreInteractions(messages);
        verify(jdbc, times(1)).queryForList(anyString(), eq(String.class), eq(recipient));
    }

    @ParameterizedTest
    @ValueSource(strings = {"seed:test_user_1", "@username", "0", "-123", "9223372036854775808", "1.5"})
    public void syntheticAndInvalidExternalIdsCannotBeUsedAsRecipients(String externalId) {
        when(jdbc.queryForList(anyString(), eq(String.class), eq(recipient))).thenReturn(List.of(externalId));
        assertThrows(BoardResultDeliveryException.class, () -> sender.sendProtocol(recipient, result));
        verifyNoInteractions(client, messages);
    }

    @Test
    public void missingAndAmbiguousBindingsFailWithoutSendingToAnArbitraryAccount() {
        when(jdbc.queryForList(anyString(), eq(String.class), eq(recipient))).thenReturn(List.of());
        assertThrows(BoardResultDeliveryException.class, () -> sender.sendProtocol(recipient, result));
        when(jdbc.queryForList(anyString(), eq(String.class), eq(recipient))).thenReturn(List.of("5000000001", "5000000002"));
        assertThrows(BoardResultDeliveryException.class, () -> sender.sendProtocol(recipient, result));
        verifyNoInteractions(client, messages);
    }

    @Test
    public void blockedBotOrDatabaseFailureIsExposedWithoutTelegramOrSpringTypesInThePort() throws Exception {
        var blocked = new TelegramApiException("simulated blocked bot");
        doThrow(blocked).when(messages).requestConfirmation(client, 5_000_000_001L, result);
        BoardResultDeliveryException failure = assertThrows(BoardResultDeliveryException.class, () -> sender.requestConfirmation(recipient, result));
        assertSame(blocked, failure.getCause());
        when(jdbc.queryForList(anyString(), eq(String.class), eq(recipient)))
                .thenThrow(new DataAccessResourceFailureException("simulated database failure"));
        assertThrows(BoardResultDeliveryException.class, () -> sender.sendFullResult(recipient, result));
        verify(messages, never()).sendFullResult(any(), anyLong(), any(), any(), anyBoolean());
    }
}
