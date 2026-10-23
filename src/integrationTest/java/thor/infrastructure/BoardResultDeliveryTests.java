package thor.infrastructure;

import org.springframework.test.context.bean.override.mockito.MockitoBean;
import thor.bridge_tournament.core.port.output.BoardResultSender;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.generics.TelegramClient;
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

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ContextConfiguration(classes = thor.bridge_tournament.BridgeTournamentApplication.class)
@Testcontainers
@ActiveProfiles("test")
@ComponentScan(basePackages = {"thor.bridge_tournament.core.service", "thor.bridge_tournament.infrastructure"})
class BoardResultDeliveryTests {
    @MockitoBean
    private BoardResultSender notificationSender;

    @Autowired private UserService users;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private EntityManager entityManager;
    private final TelegramClient client = mock(TelegramClient.class);
    private TelegramBoardResultSender sender;

    @BeforeEach
    void configureSenderWithoutARealTelegramClient() {
        sender = new TelegramBoardResultSender(jdbc, client, new BoardResultMessages(new HtmlProtocolCreator()));
    }

    @Test
    void resolvesInternalUuidThroughTelegramBindingAndIgnoresOtherUsersAndProviders() throws Exception {
        UUID recipient = user();
        UUID other = user();
        link(recipient, "TELEGRAM", "5000000041");
        link(recipient, "WEB", "5000000042");
        link(other, "TELEGRAM", "5000000043");
        int accountsBefore = jdbc.queryForObject("SELECT count(*) FROM external_accounts", Integer.class);
        int entriesBefore = jdbc.queryForObject("SELECT count(*) FROM board_entries", Integer.class);

        sender.requestConfirmation(recipient, result(other));

        var message = ArgumentCaptor.forClass(SendMessage.class);
        verify(client).execute(message.capture());
        assertEquals("5000000041", message.getValue().getChatId());
        assertTrue(message.getValue().getText().contains("Очки (NS): 420"));
        assertEquals(accountsBefore, jdbc.queryForObject("SELECT count(*) FROM external_accounts", Integer.class));
        assertEquals(entriesBefore, jdbc.queryForObject("SELECT count(*) FROM board_entries", Integer.class));
    }

    @Test
    void syntheticAccountsAndProfilesWithoutTelegramBindingAreNotContacted() {
        UUID synthetic = user();
        UUID webOnly = user();
        link(synthetic, "TELEGRAM", "seed:test_user_1");
        link(webOnly, "WEB", "5000000044");
        assertThrows(BoardResultDeliveryException.class, () -> sender.sendProtocol(synthetic, result(synthetic)));
        assertThrows(BoardResultDeliveryException.class, () -> sender.requestConfirmation(webOnly, result(webOnly)));
        verifyNoInteractions(client);
    }

    @Test
    void removedProfilesAreExcludedEvenIfTheirTelegramAccountIsStillLinked() {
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
