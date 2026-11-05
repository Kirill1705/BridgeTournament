package thor.bridge_tournament.presentation.telegram.handler;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;
import thor.bridge_tournament.presentation.telegram.session.UserSession;
import thor.bridge_tournament.presentation.telegram.TelegramCommand;

import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.List;

@Component
@RequiredArgsConstructor
public class LeaveTournamentHandler implements CommandHandler {
    @Getter
    private final TelegramCommand command = TelegramCommand.LEAVE;
    private final TournamentService tournaments;

    @Override
    public Optional<UserSession> handle(Update update, TelegramClient client, UUID userId) throws TelegramApiException {
        List<UserDto> removed = tournaments.leaveTournament(userId);
        String message = removed.size() == 1 ? "Вы покинули турнир."
                : "Ваша пара покинула турнир: " + removed.stream().map(TournamentMessages::user).collect(Collectors.joining(" — "));
        TournamentMessages.send(client, TelegramUtils.getChatId(update), message);
        return Optional.empty();
    }

    @Override
    public String getDescription() {
        return "Покинуть турнир вместе с партнёром";
    }
}
