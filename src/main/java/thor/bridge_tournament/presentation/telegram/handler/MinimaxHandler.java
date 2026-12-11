package thor.bridge_tournament.presentation.telegram.handler;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.input.BoardDealService;
import thor.bridge_tournament.core.port.input.BoardMinimaxService;
import thor.bridge_tournament.presentation.telegram.BoardLookupMode;
import thor.bridge_tournament.presentation.telegram.TelegramCommand;
import thor.bridge_tournament.presentation.telegram.session.BoardSelectionInput;
import thor.bridge_tournament.presentation.telegram.session.MinimaxSession;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.util.Optional;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class MinimaxHandler implements BoardLookupHandler {
    @Getter private final TelegramCommand command = TelegramCommand.MINIMAX;
    private final BoardDealService deals;
    private final BoardMinimaxService calculations;

    @Override
    public String getDescription() {
        return "Рассчитать минимакс";
    }

    @Override
    public Optional<UserSession> handle(Update update, TelegramClient client, UUID userId, BoardLookupMode mode)
            throws TelegramApiException {
        return BoardSelectionInput.open(deals, userId, update, client, mode, (context, activeClient) -> {
            MinimaxSession session = new MinimaxSession(calculations, userId, context, update, mode);
            session.sendBoardPrompt(activeClient);
            return session;
        });
    }
}
