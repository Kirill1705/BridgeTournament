package thor.bridge_tournament.presentation.telegram.handler;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.dto.board.BoardHandContextDto;
import thor.bridge_tournament.core.port.input.BoardDealService;
import thor.bridge_tournament.presentation.telegram.HandPhotos;
import thor.bridge_tournament.presentation.telegram.TelegramCommand;
import thor.bridge_tournament.presentation.telegram.session.HandSession;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.util.Optional;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class HandIdHandler implements CommandHandler {
    @Getter private final TelegramCommand command = TelegramCommand.HAND_ID;
    private final BoardDealService service;
    private final HandPhotos photos;

    @Override
    public String getDescription() {
        return "Ввести руку по ID сдачи";
    }

    @Override
    public Optional<UserSession> handle(Update update, TelegramClient client, UUID userId) throws TelegramApiException {
        var session = new HandSession(service, photos, userId, new BoardHandContextDto(null, null, false), update);
        session.sendBoardPrompt(client);
        return Optional.of(session);
    }
}
