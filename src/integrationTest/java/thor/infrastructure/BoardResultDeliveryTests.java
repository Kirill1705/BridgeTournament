package thor.infrastructure;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import thor.bridge_tournament.core.exception.BoardResultDeliveryException;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.board.PairBoardResult;
import thor.bridge_tournament.core.port.input.UserService;
import thor.bridge_tournament.infrastructure.TelegramBoardResultSender;
import thor.bridge_tournament.presentation.html.HtmlProtocolCreator;
import thor.bridge_tournament.presentation.telegram.BoardResultMessages;

import java.util.Map;
import java.util.UUID;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@InfrastructureTest
public class BoardResultDeliveryTests {
    @Autowired private UserService users;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private EntityManager entityManager;
    private final TelegramClient client = mock(TelegramClient.class);
    private TelegramBoardResultSender sender;

    @BeforeEach
    public void configureSenderWithoutARealTelegramClient() {
        sender = new TelegramBoardResultSender(jdbc, client, new BoardResultMessages(new HtmlProtocolCreator()));
    }

    @Test
    public void bulkTextUsesOneAccountQueryAndContinuesAfterBlockedOrMissingRecipients() throws Exception {
        UUID blocked = user();
        UUID reachable = user();
        UUID missing = user();
        link(blocked, "TELEGRAM", "5000000051");
        link(reachable, "TELEGRAM", "5000000052");
        link(reachable, "WEB", "5000000053");
        JdbcTemplate observedJdbc = spy(jdbc);
        sender = new TelegramBoardResultSender(observedJdbc, client, new BoardResultMessages(new HtmlProtocolCreator()));
        doAnswer(call -> {
            SendMessage message = call.getArgument(0);
            if (message.getChatId().equals("5000000051")) {
                throw new TelegramApiException("simulated blocked bot");
            }
            return null;
        }).when(client).execute(any(SendMessage.class));
        assertDoesNotThrow(() -> sender.sendMessage(List.of(blocked, missing, reachable, reachable), "Турнир начался"));
        ArgumentCaptor<SendMessage> sent = ArgumentCaptor.forClass(SendMessage.class);
        verify(client, times(2)).execute(sent.capture());
        assertEquals(Set.of("5000000051", "5000000052"), sent.getAllValues().stream().map(SendMessage::getChatId)
                .collect(java.util.stream.Collectors.toSet()));
        assertTrue(sent.getAllValues().stream().allMatch(message -> message.getText().equals("Турнир начался")));
        verify(observedJdbc, times(1)).query(any(PreparedStatementCreator.class), any(RowCallbackHandler.class));
        verify(observedJdbc, never()).queryForList(anyString(), eq(String.class), any(UUID.class));
    }

    @Test
    public void resolvesInternalUuidThroughTelegramBindingAndIgnoresOtherUsersAndProviders() throws Exception {
        UUID recipient = user();
        UUID other = user();
        link(recipient, "TELEGRAM", "5000000041");
        link(recipient, "WEB", "5000000042");
        link(other, "TELEGRAM", "5000000043");
        int accountsBefore = jdbc.queryForObject("SELECT count(*) FROM external_accounts", Integer.class);
        int entriesBefore = jdbc.queryForObject("SELECT count(*) FROM board_entries", Integer.class);

        sender.requestConfirmation(recipient, result(other));

        ArgumentCaptor<SendMessage> message = ArgumentCaptor.forClass(SendMessage.class);
        verify(client).execute(message.capture());
        assertEquals("5000000041", message.getValue().getChatId());
        assertTrue(message.getValue().getText().contains("Очки (NS): 420"));
        assertEquals(accountsBefore, jdbc.queryForObject("SELECT count(*) FROM external_accounts", Integer.class));
        assertEquals(entriesBefore, jdbc.queryForObject("SELECT count(*) FROM board_entries", Integer.class));
    }

    @Test
    public void syntheticAccountsAndProfilesWithoutTelegramBindingAreNotContacted() {
        UUID synthetic = user();
        UUID webOnly = user();
        link(synthetic, "TELEGRAM", "seed:test_user_1");
        link(webOnly, "WEB", "5000000044");
        assertThrows(BoardResultDeliveryException.class, () -> sender.sendProtocol(synthetic, result(synthetic)));
        assertThrows(BoardResultDeliveryException.class, () -> sender.requestConfirmation(webOnly, result(webOnly)));
        verifyNoInteractions(client);
    }

    @Test
    public void removedProfilesAreExcludedEvenIfTheirTelegramAccountIsStillLinked() {
        UUID removed = user();
        link(removed, "TELEGRAM", "5000000045");
        jdbc.update("UPDATE users SET removed = true WHERE id = ?", removed);
        assertThrows(BoardResultDeliveryException.class, () -> sender.sendFullResult(removed, result(removed)));
        verifyNoInteractions(client);
    }

    private UUID user() {
        return users.register(new UserDto(null, null, "Анна", "Иванова", 5d));
    }

    private void link(UUID userId, String provider, String externalId) {
        entityManager.flush();
        jdbc.update("INSERT INTO external_accounts(provider, external_id, user_id) VALUES (?, ?, ?)", provider, externalId, userId);
    }

    private PairBoardResult result(UUID writer) {
        var profile = new UserDto(writer, null, "Анна", "Иванова", 5d);
        var entry = new BoardEntryDto(UUID.randomUUID(), new BoardDto(107, 7, "N", "-"),
                null, null, profile, "4S", "N", "cK", 0, 420);
        return new PairBoardResult(entry.id(), "IMP", 420, 6d, Map.of(entry, 6d));
    }
}
