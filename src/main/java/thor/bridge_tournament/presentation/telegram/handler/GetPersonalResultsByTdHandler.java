package thor.bridge_tournament.presentation.telegram.handler;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.port.input.TournamentResultService;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.presentation.telegram.PersonalResultsMessages;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;
import thor.bridge_tournament.presentation.telegram.session.GetPersonalResultsByTdSession;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.util.Optional;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class GetPersonalResultsByTdHandler implements CommandHandler {
    @Getter private final String name = "personalresultsbytd";
    private final TournamentResultService results;
    private final TournamentService tournaments;
    private final PersonalResultsMessages messages;

    @Override public boolean canHandle(String command) { return name.equalsIgnoreCase(command); }
    @Override public String getDescription() { return "Личные результаты игрока"; }

    @Override
    public Optional<UserSession> handle(Update update, TelegramClient client, UUID userId) throws TelegramApiException {
        if (tournaments.getTds(userId).stream().noneMatch(td -> td.id().equals(userId))) {
            throw new DomainValidationException("Эта команда доступна только судье текущего турнира");
        }
        var candidates = TournamentMessages.allPlayers(tournaments.getAllPlayers(userId));
        var session = new GetPersonalResultsByTdSession(results, messages, userId, update, candidates);
        session.sendInfo(client);
        return Optional.of(session);
    }
}
