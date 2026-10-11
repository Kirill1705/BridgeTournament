package thor.bridge_tournament.presentation.telegram.handler;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.InputFile;
import org.telegram.telegrambots.meta.api.methods.send.SendDocument;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.input.TournamentResultService;
import thor.bridge_tournament.presentation.html.HtmlProtocolCreator;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.util.Optional;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class GetTournamentResultsHandler implements CommandHandler {
    @Getter
    private final String name = "tournamentresults";
    private final TournamentResultService service;
    private final HtmlProtocolCreator creator;

    @Override
    public boolean canHandle(String command) {
        return name.equalsIgnoreCase(command);
    }

    @Override
    public Optional<UserSession> handle(Update update, TelegramClient client, UUID userId) throws TelegramApiException {
        long chatId = TelegramUtils.getChatId(update);
        var results = service.getResults(userId);
        TournamentMessages.results(client, chatId, results.ranks());
        var file = creator.create(results);
        try {
            client.execute(SendDocument.builder().chatId(chatId).caption("Результаты текущего турнира")
                    .document(new InputFile(file, "tournament-results.html")).build());
        } finally {
            if (!file.delete()) {
                file.deleteOnExit();
            }
        }
        return Optional.empty();
    }

    @Override
    public String getDescription() {
        return "Показать места и очки пар и получить HTML с итогами турнира";
    }
}
