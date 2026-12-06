package thor.bridge_tournament.presentation.telegram.handler;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.input.TournamentBoardEntryService;
import thor.bridge_tournament.core.port.input.TournamentEntryOptionsService;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.presentation.telegram.TelegramCommand;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;
import thor.bridge_tournament.presentation.telegram.session.AddTournamentEntrySession;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.util.Optional;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class AddEntryOutsideMovementHandler implements CommandHandler {
    @Getter private final TelegramCommand command = TelegramCommand.ADD_ENTRY_OUTSIDE;
    private final TournamentBoardEntryService entries;
    private final TournamentService tournaments;
    private final TournamentEntryOptionsService options;

    @Override
    public String getDescription() {
        return "Ввести результат вне расписания";
    }

    @Override
    public Optional<UserSession> handle(Update update, TelegramClient client, UUID userId) throws TelegramApiException {
        if (tournaments.getOutsideMovementEntryContext(userId).opponents().isEmpty()) {
            TournamentMessages.send(client, TelegramUtils.getChatId(update), "В турнире пока нет другой пары для ввода результата.");
            return Optional.empty();
        }
        return Optional.of(AddTournamentEntrySession.outsideMovement(update, client, entries, userId, options));
    }
}
