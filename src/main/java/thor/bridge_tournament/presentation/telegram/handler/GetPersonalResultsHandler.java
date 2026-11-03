package thor.bridge_tournament.presentation.telegram.handler;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.input.TournamentResultService;
import thor.bridge_tournament.presentation.telegram.PersonalResultsMessages;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.util.Optional;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class GetPersonalResultsHandler implements CommandHandler {
    @Getter private final String name = "personalresults";
    private final TournamentResultService results;
    private final PersonalResultsMessages messages;

    @Override public boolean canHandle(String command) { return name.equalsIgnoreCase(command); }
    @Override public String getDescription() { return "Личные результаты пары"; }

    @Override
    public Optional<UserSession> handle(Update update, TelegramClient client, UUID userId) throws TelegramApiException {
        messages.send(client, TelegramUtils.getChatId(update), results.getPersonalResults(userId));
        return Optional.empty();
    }
}
