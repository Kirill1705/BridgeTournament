package thor.bridge_tournament.presentation.telegram.handler;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.exception.TournamentAccessException;
import thor.bridge_tournament.core.port.input.MovementService;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.presentation.telegram.session.GetMovementCardByTdSession;
import thor.bridge_tournament.presentation.telegram.session.UserSession;
import thor.bridge_tournament.presentation.telegram.TelegramCommand;

import java.util.Optional;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class GetMovementCardByTdHandler implements CommandHandler {
    @Getter
    private final TelegramCommand command = TelegramCommand.MOVEMENT_CARD_BY_TD;
    private final MovementService movements;
    private final TournamentService tournaments;

    @Override
    public Optional<UserSession> handle(Update update, TelegramClient client, UUID userId) throws TelegramApiException {
        if (tournaments.getTds(userId).stream().noneMatch(td -> td.id().equals(userId))) {
            throw new TournamentAccessException(null, TournamentAccessException.Reason.DIRECTOR_REQUIRED);
        }
        var session = new GetMovementCardByTdSession(movements, tournaments, userId, update);
        session.sendInfo(client);
        return Optional.of(session);
    }

    @Override
    public String getDescription() {
        return "Карточка движения игрока";
    }
}
