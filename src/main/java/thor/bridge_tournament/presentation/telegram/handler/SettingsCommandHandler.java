package thor.bridge_tournament.presentation.telegram.handler;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.input.SettingsEditor;
import thor.bridge_tournament.core.port.input.UserSettingsService;
import thor.bridge_tournament.presentation.telegram.session.SettingsSession;
import thor.bridge_tournament.presentation.telegram.session.UserSession;
import thor.bridge_tournament.presentation.telegram.TelegramCommand;

import java.util.Optional;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class SettingsCommandHandler implements CommandHandler {
    @Getter
    private final TelegramCommand command = TelegramCommand.SETTINGS;
    private final UserSettingsService service;

    @Override
    public Optional<UserSession> handle(Update update, TelegramClient client, UUID userId) {
        SettingsEditor editor = new SettingsEditor(service.getSettings(), key -> service.getSetting(userId, key),
                (key, input) -> service.setSetting(userId, key, input));
        return Optional.of(new SettingsSession(editor, update, client));
    }

    @Override
    public String getDescription() {
        return "Мои настройки";
    }
}
