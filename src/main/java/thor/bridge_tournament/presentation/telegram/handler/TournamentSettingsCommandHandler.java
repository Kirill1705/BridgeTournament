package thor.bridge_tournament.presentation.telegram.handler;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.input.TournamentSettingsService;
import thor.bridge_tournament.presentation.telegram.TelegramCommand;
import thor.bridge_tournament.presentation.telegram.session.SettingsSession;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.util.Optional;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class TournamentSettingsCommandHandler implements CommandHandler {
    @Getter
    private final TelegramCommand command = TelegramCommand.TOURNAMENT_SETTINGS;
    private final TournamentSettingsService service;

    @Override
    public Optional<UserSession> handle(Update update, TelegramClient client, UUID userId) {
        return Optional.of(new SettingsSession(service.editSettings(userId), update, client));
    }

    @Override
    public String getDescription() {
        return "Настройки турнира";
    }
}
