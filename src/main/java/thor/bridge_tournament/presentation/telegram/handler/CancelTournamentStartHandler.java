package thor.bridge_tournament.presentation.telegram.handler;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.presentation.telegram.TelegramCommand;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.util.Optional;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class CancelTournamentStartHandler implements CommandHandler {
    @Getter
    private final TelegramCommand command = TelegramCommand.CANCEL_TOURNAMENT_START;
    private final TournamentService tournaments;

    @Override
    public Optional<UserSession> handle(Update update, TelegramClient client, UUID directorId) throws TelegramApiException {
        tournaments.cancelTournamentStart(directorId);
        TournamentMessages.send(client, TelegramUtils.getChatId(update),
                "Старт турнира отменён. Расписание сброшено. Можно изменить состав участников и запустить турнир заново.");
        return Optional.empty();
    }

    @Override
    public String getDescription() {
        return "Отменить старт турнира";
    }
}
