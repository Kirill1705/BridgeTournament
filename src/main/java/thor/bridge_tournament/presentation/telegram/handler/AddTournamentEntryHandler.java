package thor.bridge_tournament.presentation.telegram.handler;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.input.MovementService;
import thor.bridge_tournament.core.port.input.TournamentBoardEntryService;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.input.TournamentEntryOptionsService;
import thor.bridge_tournament.core.port.dto.tournament.TournamentEntryContextDto;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import thor.bridge_tournament.presentation.telegram.session.AddTournamentEntrySession;
import thor.bridge_tournament.presentation.telegram.session.UserSession;
import thor.bridge_tournament.presentation.telegram.TelegramCommand;

import java.util.Optional;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class AddTournamentEntryHandler implements CommandHandler {
    @Getter
    private final TelegramCommand command = TelegramCommand.ADD_TOURNAMENT_ENTRY;
    private final TournamentBoardEntryService service;
    private final MovementService movements;
    private final TournamentService tournaments;
    private final TournamentEntryOptionsService options;

    @Override
    public Optional<UserSession> handle(Update update, TelegramClient client, UUID userId) throws TelegramApiException {
        TournamentEntryContextDto context = tournaments.getBoardEntryContext(userId);
        if (!context.withMovement() && context.opponents().isEmpty()) {
            TournamentMessages.send(client, TelegramUtils.getChatId(update), "В турнире пока нет другой пары для ввода результата.");
            return Optional.empty();
        }
        return Optional.of(new AddTournamentEntrySession(update, client, service, movements, userId, context, options));
    }

    @Override
    public String getDescription() {
        return "Ввести результат сдачи";
    }
}
