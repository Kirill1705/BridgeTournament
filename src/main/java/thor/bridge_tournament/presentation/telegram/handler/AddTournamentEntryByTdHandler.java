package thor.bridge_tournament.presentation.telegram.handler;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.exception.TournamentAccessException;
import thor.bridge_tournament.core.port.input.TournamentBoardEntryService;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.input.TournamentEntryOptionsService;
import thor.bridge_tournament.presentation.telegram.session.AddTournamentEntryByTdSession;
import thor.bridge_tournament.presentation.telegram.session.UserSession;
import thor.bridge_tournament.presentation.telegram.TelegramCommand;

import java.util.Optional;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class AddTournamentEntryByTdHandler implements CommandHandler {
    @Getter
    private final TelegramCommand command = TelegramCommand.ADD_TOURNAMENT_ENTRY_BY_TD;
    private final TournamentBoardEntryService service;
    private final TournamentService tournaments;
    private final TournamentEntryOptionsService options;

    @Override
    public Optional<UserSession> handle(Update update, TelegramClient client, UUID userId) {
        if (tournaments.getTds(userId).stream().noneMatch(td -> td.id().equals(userId))) {
            throw new TournamentAccessException(null, TournamentAccessException.Reason.DIRECTOR_REQUIRED);
        }
        return Optional.of(new AddTournamentEntryByTdSession(update, client, service, tournaments, userId,
                options, options.isDirectorTournamentWithMovement(userId)));
    }

    @Override
    public String getDescription() {
        return "Судье ввести результат сдачи";
    }
}
