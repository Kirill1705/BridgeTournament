package thor.bridge_tournament.presentation.telegram.handler;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.dto.board.BoardHandContextDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentChoiceDto;
import thor.bridge_tournament.core.port.input.BoardDealService;
import thor.bridge_tournament.presentation.telegram.BoardLookupMode;
import thor.bridge_tournament.presentation.telegram.TelegramCommand;
import thor.bridge_tournament.presentation.telegram.session.ClearDealSession;
import thor.bridge_tournament.presentation.telegram.session.TournamentChoiceInput;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.util.Optional;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class ClearDealHandler implements BoardLookupHandler {
    @Getter private final TelegramCommand command = TelegramCommand.CLEAR_DEAL;
    private final BoardDealService service;

    @Override
    public String getDescription() {
        return "Очистить расклад";
    }

    @Override
    public Optional<UserSession> handle(Update update, TelegramClient client, UUID userId, BoardLookupMode mode)
            throws TelegramApiException {
        if (mode == BoardLookupMode.INTERNAL_ID) return Optional.of(open(update, client, userId, mode, Optional.empty()));
        return TournamentChoiceInput.open(service.getTournamentChoices(userId), update, client,
                (choice, activeClient) -> open(update, activeClient, userId, mode, choice));
    }

    private UserSession open(Update update, TelegramClient client, UUID userId, BoardLookupMode mode,
                             Optional<TournamentChoiceDto> choice) throws TelegramApiException {
        BoardHandContextDto context = choice.map(tournament -> new BoardHandContextDto(tournament.id(), tournament.name(), false))
                .orElse(null);
        ClearDealSession session = new ClearDealSession(service, userId, update, context, mode);
        session.sendBoardPrompt(client);
        return session;
    }
}
