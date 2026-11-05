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
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentReportDto;
import thor.bridge_tournament.presentation.html.HtmlProtocolCreator;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;
import thor.bridge_tournament.presentation.telegram.session.UserSession;
import thor.bridge_tournament.presentation.telegram.TelegramCommand;

import java.util.Optional;
import java.util.UUID;
import java.io.File;

@Component
@RequiredArgsConstructor
public class GetTournamentResultsHandler implements CommandHandler {
    @Getter
    private final TelegramCommand command = TelegramCommand.TOURNAMENT_RESULTS;
    private final TournamentResultService service;
    private final HtmlProtocolCreator creator;

    @Override
    public Optional<UserSession> handle(Update update, TelegramClient client, UUID userId) throws TelegramApiException {
        long chatId = TelegramUtils.getChatId(update);
        TournamentReportDto report = service.getReport(userId, extended());
        TournamentMessages.results(client, chatId, report.results().ranks());
        File file = creator.create(report);
        try {
            client.execute(SendDocument.builder().chatId(chatId).caption("Результаты текущего турнира")
                    .document(new InputFile(file, extended() ? "extended-tournament-results.html" : "tournament-results.html")).build());
        } finally {
            if (!file.delete()) {
                file.deleteOnExit();
            }
        }
        return Optional.empty();
    }

    @Override
    public String getDescription() {
        return "Результаты турнира";
    }

    protected boolean extended() {
        return false;
    }
}
