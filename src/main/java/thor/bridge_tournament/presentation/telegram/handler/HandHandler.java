package thor.bridge_tournament.presentation.telegram.handler;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.input.BoardDealService;
import thor.bridge_tournament.presentation.telegram.HandPhotos;
import thor.bridge_tournament.presentation.telegram.BoardLookupMode;
import thor.bridge_tournament.presentation.telegram.TelegramCommand;
import thor.bridge_tournament.presentation.telegram.session.HandSession;
import thor.bridge_tournament.presentation.telegram.session.BoardSelectionInput;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.util.Optional;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class HandHandler implements BoardLookupHandler {
    @Getter private final TelegramCommand command = TelegramCommand.HAND;
    private final BoardDealService service;
    private final HandPhotos photos;

    @Override
    public String getDescription() {
        return "Ввести руку";
    }

    @Override
    public Optional<UserSession> handle(Update update, TelegramClient client, UUID userId, BoardLookupMode mode)
            throws TelegramApiException {
        return BoardSelectionInput.open(service, userId, update, client, mode, (context, activeClient) -> {
            HandSession session = new HandSession(service, photos, userId, context, update, mode);
            session.sendBoardPrompt(activeClient);
            return session;
        });
    }
}
