package thor.bridge_tournament.presentation.telegram.handler;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.input.MovementService;
import thor.bridge_tournament.core.port.input.TournamentBoardEntryService;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import thor.bridge_tournament.presentation.html.HtmlProtocolCreator;
import thor.bridge_tournament.presentation.telegram.session.AddTournamentEntrySession;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.util.Optional;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class AddTournamentEntryHandler implements CommandHandler {
    @Getter
    private final String name = "addtournamententry";
    private final TournamentBoardEntryService service;
    private final MovementService movements;
    private final HtmlProtocolCreator creator;
    private final TournamentService tournaments;

    @Override
    public boolean canHandle(String command) {
        return name.equalsIgnoreCase(command);
    }

    @Override
    public Optional<UserSession> handle(Update update, TelegramClient client, UUID userId) throws TelegramApiException {
        var context = tournaments.getBoardEntryContext(userId);
        if (!context.withMovement() && context.opponents().isEmpty()) {
            TournamentMessages.send(client, TelegramUtils.getChatId(update), "В турнире пока нет другой пары для ввода результата.");
            return Optional.empty();
        }
        return Optional.of(new AddTournamentEntrySession(update, client, service, movements, creator, userId, context));
    }

    @Override
    public String getDescription() {
        return "Ввести результат сдачи текущего турнира по номеру";
    }
}
