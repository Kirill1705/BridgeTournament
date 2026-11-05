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
import thor.bridge_tournament.presentation.telegram.TelegramCommand;

import java.util.Optional;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class FinishTournamentHandler implements CommandHandler {
    @Getter
    private final TelegramCommand command = TelegramCommand.FINISH_TOURNAMENT;
    private final TournamentService tournaments;

    @Override
    public Optional<UserSession> handle(Update update, TelegramClient client, UUID tdId) throws TelegramApiException {
        tournaments.finishTournament(tdId);
        TournamentMessages.send(client, TelegramUtils.getChatId(update),
                "Турнир завершён. Результаты доступны всем участникам; ввод и исправление результатов закрыты, в том числе для судей.");
        return Optional.empty();
    }

    @Override
    public String getDescription() {
        return "Завершить турнир";
    }
}
