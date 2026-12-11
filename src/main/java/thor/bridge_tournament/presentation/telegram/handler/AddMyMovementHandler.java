package thor.bridge_tournament.presentation.telegram.handler;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.input.MovementService;
import thor.bridge_tournament.presentation.telegram.TelegramCommand;
import thor.bridge_tournament.presentation.telegram.TelegramFileUtils;
import thor.bridge_tournament.presentation.telegram.session.AddMovementSession;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.util.Optional;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class AddMyMovementHandler implements CommandHandler {
    @Getter
    private final TelegramCommand command = TelegramCommand.ADD_MY_MOVEMENT;
    private final TelegramFileUtils fileUtils;
    private final MovementService movements;

    @Override
    public Optional<UserSession> handle(Update update, TelegramClient client, UUID userId) {
        return Optional.of(AddMovementSession.open(movements, fileUtils, userId, null, update, client));
    }

    @Override
    public String getDescription() {
        return "Добавить свой шаблон движения";
    }
}
