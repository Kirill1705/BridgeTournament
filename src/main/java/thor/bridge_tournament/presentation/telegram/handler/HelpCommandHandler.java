package thor.bridge_tournament.presentation.telegram.handler;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class HelpCommandHandler implements CommandHandler {
    @Getter
    private final String name = "help";

    private final List<CommandHandler> commands;

    @Override
    public boolean canHandle(String command) {
        return command.equalsIgnoreCase(name);
    }

    @Override
    public Optional<UserSession> handle(Update update, TelegramClient telegramClient, UUID userId) throws TelegramApiException {
        StringBuilder builder = new StringBuilder();
        for (CommandGroup group : CommandGroup.values()) {
            List<CommandHandler> grouped = commands.stream()
                    .filter(command -> !(command instanceof AdminCommandHandler))
                    .filter(command -> CommandGroup.of(command.getName()) == group)
                    .toList();
            if (grouped.isEmpty()) {
                continue;
            }
            if (!builder.isEmpty()) {
                builder.append("\n");
            }
            builder.append(group.getTitle()).append(":\n");
            for (CommandHandler command : grouped) {
                builder.append("/").append(command.getName()).append(" - ").append(command.getDescription()).append("\n");
            }
        }
        SendMessage message = SendMessage.builder()
                .chatId(TelegramUtils.getChatId(update))
                .text(builder.toString())
                .build();
        telegramClient.execute(message);
        return Optional.empty();
    }

    @Override
    public String getDescription() {
        return "Список команд";
    }
}
