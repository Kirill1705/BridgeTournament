package thor.bridge_tournament.presentation.telegram.handler;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.methods.send.SendDocument;
import org.telegram.telegrambots.meta.api.objects.InputFile;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.presentation.telegram.TelegramCommand;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Optional;
import java.util.UUID;

@Component
public class McpAgentGuideHandler implements CommandHandler {
    private static final String FILENAME = "bridge-mcp-telegram-quickstart.txt";
    private static final ClassPathResource GUIDE = new ClassPathResource("telegram/" + FILENAME);

    @Override
    public TelegramCommand getCommand() {
        return TelegramCommand.MCP_AGENT_GUIDE;
    }

    @Override
    public String getDescription() {
        return "Инструкция для агента";
    }

    @Override
    public Optional<UserSession> handle(Update update, TelegramClient client, UUID userId) throws TelegramApiException {
        try (InputStream guide = GUIDE.getInputStream()) {
            client.execute(SendDocument.builder().chatId(TelegramUtils.getChatId(update))
                    .document(new InputFile(guide, FILENAME)).build());
        } catch (IOException error) {
            throw new UncheckedIOException("Не удалось открыть инструкцию для агента", error);
        }
        return Optional.empty();
    }
}
