package thor.bridge_tournament.presentation.telegram.handler;

import lombok.Getter;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.input.UserService;
import thor.bridge_tournament.presentation.telegram.TelegramAdminAccess;
import thor.bridge_tournament.presentation.telegram.session.RegisterSession;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

@Component
public class RegisterUserCommandHandler extends AdminCommandHandler {
    @Getter
    private final String name = "registeruser";
    private final UserService users;

    public RegisterUserCommandHandler(TelegramAdminAccess admins, UserService users) {
        super(admins);
        this.users = users;
    }

    @Override
    public boolean canHandle(String command) {
        return name.equalsIgnoreCase(command);
    }

    @Override
    protected UserSession createSession(Update update, TelegramClient client) {
        return new RegisterSession(update, client, users);
    }

    @Override
    public String getDescription() {
        return "Создать профиль игрока";
    }
}
