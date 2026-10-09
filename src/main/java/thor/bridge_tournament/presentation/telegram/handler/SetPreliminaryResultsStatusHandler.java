package thor.bridge_tournament.presentation.telegram.handler;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.util.Optional;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class SetPreliminaryResultsStatusHandler implements CommandHandler {
    @Getter
    private final String name = "preliminaryresults";
    private final TournamentService tournaments;

    @Override
    public boolean canHandle(String command) {
        return name.equalsIgnoreCase(command);
    }

    @Override
    public Optional<UserSession> handle(Update update, TelegramClient client, UUID tdId) throws TelegramApiException {
        tournaments.setPreliminaryResultsStatus(tdId);
        TournamentMessages.send(client, TelegramUtils.getChatId(update),
                "Предварительные результаты опубликованы. Игрокам доступны /tournamentresults и /tournamentprotocols. Ввод результатов ещё открыт.");
        return Optional.empty();
    }

    @Override
    public String getDescription() {
        return "Опубликовать предварительные результаты текущего турнира";
    }
}
