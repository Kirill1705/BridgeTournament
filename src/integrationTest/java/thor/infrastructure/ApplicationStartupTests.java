package thor.infrastructure;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.context.ApplicationContext;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.BridgeTournamentApplication;
import thor.bridge_tournament.core.port.output.BoardResultSender;
import thor.bridge_tournament.presentation.telegram.TelegramBotMainClass;
import thor.bridge_tournament.presentation.telegram.TelegramCommand;
import thor.bridge_tournament.presentation.telegram.handler.CommandHandler;

import java.util.Collection;
import java.util.EnumSet;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.junit.jupiter.api.Assertions.assertEquals;

@SpringBootTest(classes = BridgeTournamentApplication.class, properties = {
        "telegrambots.enabled=false",
        "bot.token=test-token"
})
@ActiveProfiles("test")
public class ApplicationStartupTests {
    @Autowired
    private ApplicationContext context;

    // Prevent the constructor from changing commands of a real Telegram bot.
    @MockitoBean
    private TelegramBotMainClass telegramBot;

    @MockitoBean
    private TelegramClient telegramClient;

    @Test
    public void applicationStartsWithDatabaseWithoutAServletContainer() {
        assertNotNull(context.getBean(BoardResultSender.class));
        Collection<CommandHandler> handlers = context.getBeansOfType(CommandHandler.class).values();
        Set<TelegramCommand> commands = handlers.stream().map(CommandHandler::getCommand).collect(Collectors.toSet());
        assertEquals(EnumSet.allOf(TelegramCommand.class), commands);
        assertEquals(commands.size(), handlers.size(), "Each command must have exactly one handler");
        handlers.forEach(handler ->
                assertTrue(handler.getDescription().codePointCount(0, handler.getDescription().length()) <= 35, handler.getName()));
        assertFalse(context.containsBean("servletWebServerFactory"));
        verifyNoInteractions(telegramClient);
    }
}
