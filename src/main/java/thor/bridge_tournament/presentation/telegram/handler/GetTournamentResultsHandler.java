package thor.bridge_tournament.presentation.telegram.handler;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.input.TournamentResultService;
import thor.bridge_tournament.core.port.dto.tournament.TournamentChoiceDto;
import thor.bridge_tournament.presentation.html.HtmlProtocolCreator;
import thor.bridge_tournament.presentation.telegram.session.TournamentResultsSession;
import thor.bridge_tournament.presentation.telegram.session.TournamentChoiceInput;
import thor.bridge_tournament.presentation.telegram.session.UserSession;
import thor.bridge_tournament.presentation.telegram.TelegramCommand;

import java.util.Optional;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class GetTournamentResultsHandler implements CommandHandler {
    @Getter
    private final TelegramCommand command = TelegramCommand.TOURNAMENT_RESULTS;
    private final TournamentResultService service;
    private final HtmlProtocolCreator creator;

    @Override
    public Optional<UserSession> handle(Update update, TelegramClient client, UUID userId) throws TelegramApiException {
        return TournamentChoiceInput.open(service.getTournamentChoices(userId), update, client, (choice, activeClient) -> {
            UUID selectedId = choice.map(TournamentChoiceDto::id).orElse(null);
            TournamentResultsSession session = new TournamentResultsSession(service, creator, userId, selectedId, update);
            session.sendScoringPrompt(activeClient);
            return session;
        });
    }

    @Override
    public String getDescription() {
        return "Результаты турнира";
    }
}
