package thor.bridge_tournament.presentation.telegram.handler;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.port.input.MovementService;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.input.UserService;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;
import thor.bridge_tournament.presentation.telegram.session.GetMovementCardByTdSession;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.util.Optional;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class GetMovementCardByTdHandler implements CommandHandler {
    @Getter
    private final String name = "movementcardbytd";
    private final MovementService movements;
    private final TournamentService tournaments;
    private final UserService users;

    @Override
    public boolean canHandle(String command) {
        return name.equalsIgnoreCase(command);
    }

    @Override
    public Optional<UserSession> handle(Update update, TelegramClient client, UUID userId) throws TelegramApiException {
        if (tournaments.getTds(userId).stream().noneMatch(td -> td.id().equals(userId))) {
            throw new DomainValidationException("Эта команда доступна только судье текущего турнира");
        }
        TournamentMessages.send(client, TelegramUtils.getChatId(update),
                "Введите username игрока вашего турнира, чтобы получить карточку движения его пары. Можно с @ или без него. Отмена: /cancel.");
        return Optional.of(new GetMovementCardByTdSession(movements, tournaments, users, userId, update));
    }

    @Override
    public String getDescription() {
        return "Судье показать карточку движения игрока по username";
    }
}
