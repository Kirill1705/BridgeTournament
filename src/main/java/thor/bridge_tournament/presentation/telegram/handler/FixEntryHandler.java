package thor.bridge_tournament.presentation.telegram.handler;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.input.BoardEntryEditService;
import thor.bridge_tournament.presentation.telegram.session.FixEntrySession;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.util.Optional;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class FixEntryHandler implements CommandHandler {
    @Getter
    private final String name = "fix";
    private final BoardEntryEditService service;

    @Override
    public boolean canHandle(String command) {
        return name.equalsIgnoreCase(command);
    }

    @Override
    public Optional<UserSession> handle(Update update, TelegramClient client, UUID userId) {
        return Optional.of(new FixEntrySession(update, client, service, userId, service.getLastEntry(userId)));
    }

    @Override
    public String getDescription() {
        return "Исправить последний результат";
    }
}
