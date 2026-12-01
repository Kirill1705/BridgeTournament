package thor.bridge_tournament.presentation.telegram.handler;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.input.BoardDealService;
import thor.bridge_tournament.presentation.telegram.TelegramCommand;
import thor.bridge_tournament.presentation.telegram.session.ClearDealSession;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.util.Optional;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class ClearDealHandler implements CommandHandler {
    @Getter private final TelegramCommand command = TelegramCommand.CLEAR_DEAL;
    private final BoardDealService service;

    @Override
    public String getDescription() {
        return "Очистить расклад и минимакс";
    }

    @Override
    public Optional<UserSession> handle(Update update, TelegramClient client, UUID userId) throws TelegramApiException {
        ClearDealSession session = new ClearDealSession(service, userId, update);
        session.sendBoardPrompt(client);
        return Optional.of(session);
    }
}
