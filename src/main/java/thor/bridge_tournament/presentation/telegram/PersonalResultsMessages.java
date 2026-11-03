package thor.bridge_tournament.presentation.telegram;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.methods.send.SendDocument;
import org.telegram.telegrambots.meta.api.objects.InputFile;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.dto.tournament_result.PersonalTournamentResultsDto;
import thor.bridge_tournament.presentation.html.HtmlProtocolCreator;

@Component
@RequiredArgsConstructor
public class PersonalResultsMessages {
    private final HtmlProtocolCreator creator;

    public void send(TelegramClient client, long chatId, PersonalTournamentResultsDto results) throws TelegramApiException {
        var file = creator.create(results);
        try {
            client.execute(SendDocument.builder().chatId(chatId).caption("Персональные результаты пары. Сдач: " + results.boards().size())
                    .document(new InputFile(file, "personal-results.html")).build());
        } finally {
            if (!file.delete()) file.deleteOnExit();
        }
    }
}
