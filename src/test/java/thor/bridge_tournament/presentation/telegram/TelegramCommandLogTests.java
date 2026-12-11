package thor.bridge_tournament.presentation.telegram;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.presentation.telegram.handler.CommandHandler;
import thor.bridge_tournament.presentation.telegram.handler.MainCommandHandler;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.message;

public class TelegramCommandLogTests {
    @Test
    public void recordsAuthorAndDialogOutcomeWithoutLoggingAnswers() throws Exception {
        Logger logger = (Logger) LoggerFactory.getLogger(TelegramCommandLog.class);
        var captured = new ListAppender<ILoggingEvent>();
        captured.start();
        logger.addAppender(captured);
        try {
            UUID userId = UUID.randomUUID();
            UserIdentityService identities = mock(UserIdentityService.class);
            when(identities.resolve(any(), isNull())).thenReturn(Optional.of(userId));
            UserSession dialog = mock(UserSession.class);
            CommandHandler command = mock(CommandHandler.class);
            when(command.canHandle("tournamentsettings")).thenReturn(true);
        when(command.getCommand()).thenReturn(TelegramCommand.fromName("tournamentsettings").orElseThrow());
            when(command.handle(any(), any(), eq(userId))).thenReturn(Optional.of(dialog));
            TelegramClient client = mock(TelegramClient.class);
            UserSession session = new MainCommandHandler(List.of(command), identities)
                    .handle(message("/tournamentsettings"), client, "tournamentsettings").orElseThrow();
            assertFalse(session.handleMessage(message("private answer"), client));
            when(dialog.handleMessage(any(), eq(client))).thenThrow(new DomainValidationException("Invalid choice"));
            assertThrows(DomainValidationException.class, () -> session.handleMessage(message("invalid"), client));
            doReturn(true).when(dialog).handleMessage(any(), eq(client));
            assertTrue(session.handleMessage(message("finish"), client));
            List<String> lines = captured.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
            assertTrue(lines.stream().anyMatch(line -> line.contains("outcome=received")));
            for (String outcome : List.of("dialog_started", "rejected", "dialog_completed")) {
                assertTrue(lines.stream().anyMatch(line -> line.contains("command=tournamentsettings") && line.contains("user_id=" + userId)
                        && line.contains("telegram_user_id=5000000001") && line.contains("outcome=" + outcome)));
            }
            assertTrue(lines.stream().noneMatch(line -> line.contains("private answer")));
        } finally {
            logger.detachAppender(captured);
            captured.stop();
        }
    }
}
