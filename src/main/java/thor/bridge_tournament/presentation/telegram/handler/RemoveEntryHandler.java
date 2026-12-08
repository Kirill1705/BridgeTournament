package thor.bridge_tournament.presentation.telegram.handler;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.input.MovementService;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.presentation.telegram.session.RemoveEntrySession;
import thor.bridge_tournament.presentation.telegram.session.UserSession;
import thor.bridge_tournament.presentation.telegram.TelegramCommand;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;

import java.util.Optional;
import java.util.UUID;
import java.util.List;

@Component
@RequiredArgsConstructor
public class RemoveEntryHandler implements CommandHandler {
    @Getter
    private final TelegramCommand command = TelegramCommand.REMOVE_ENTRY;
    private final MovementService movements;

    @Override
    public Optional<UserSession> handle(Update update, TelegramClient client, UUID userId) throws TelegramApiException {
        List<PairDto> pairs = movements.getPairsForWithdrawal(userId);
        if (pairs.isEmpty()) {
            TournamentMessages.send(client, TelegramUtils.getChatId(update), "Нет пар, для которых можно удалить результат или снять сдачу.");
            return Optional.empty();
        }
        var session = new RemoveEntrySession(movements, userId, update);
        session.sendPairs(client, pairs);
        return Optional.of(session);
    }

    @Override
    public String getDescription() {
        return "Удалить результат или снять сдачу";
    }
}
