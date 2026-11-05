package thor.bridge_tournament.presentation.telegram.handler;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.presentation.telegram.session.TournamentCreationSession;
import thor.bridge_tournament.presentation.telegram.session.UserSession;
import thor.bridge_tournament.presentation.telegram.TelegramCommand;

import java.util.Optional;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class TournamentCreationHandler implements CommandHandler {
    @Getter
    private final TelegramCommand command = TelegramCommand.CREATE;

    private final TournamentService service;

    @Override
    public Optional<UserSession> handle(Update update, TelegramClient telegramClient, UUID userId) {
        TournamentCreationSession session = new TournamentCreationSession(service, update, telegramClient, userId);
        return Optional.of(session);
    }

    @Override
    public String getDescription() {
        return "Создать новый турнир";
    }
}
