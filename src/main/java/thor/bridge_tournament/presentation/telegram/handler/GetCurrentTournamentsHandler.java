package thor.bridge_tournament.presentation.telegram.handler;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.input.TournamentSettingsService;
import thor.bridge_tournament.presentation.telegram.session.CurrentTournamentSession;
import thor.bridge_tournament.presentation.telegram.session.UserSession;
import thor.bridge_tournament.presentation.telegram.TelegramCommand;

import java.util.Optional;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class GetCurrentTournamentsHandler implements CommandHandler {
    private final TournamentService service;
    private final TournamentSettingsService settings;
    @Getter
    private final TelegramCommand command = TelegramCommand.CURRENT;

    @Override
    public Optional<UserSession> handle(Update update, TelegramClient client, UUID userId) throws TelegramApiException {
        CurrentTournamentSession session = new CurrentTournamentSession(service, settings, userId, update);
        return session.showTournament(client) ? Optional.of(session) : Optional.empty();
    }

    @Override
    public String getDescription() {
        return "Текущий турнир";
    }
}
