package thor.bridge_tournament.presentation.telegram.handler;

import lombok.Getter;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.core.port.input.UserService;
import thor.bridge_tournament.presentation.telegram.TelegramAdminAccess;
import thor.bridge_tournament.presentation.telegram.session.LinkTelegramSession;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

@Component
public class LinkTelegramCommandHandler extends AdminCommandHandler {
    @Getter
    private final String name = "linktg";
    private final UserService users;
    private final UserIdentityService identities;

    public LinkTelegramCommandHandler(TelegramAdminAccess admins, UserService users, UserIdentityService identities) {
        super(admins);
        this.users = users;
        this.identities = identities;
    }

    @Override
    public boolean canHandle(String command) {
        return name.equalsIgnoreCase(command);
    }

    @Override
    protected UserSession createSession(Update update, TelegramClient client) {
        return new LinkTelegramSession(update, client, users, identities);
    }

    @Override
    public String getDescription() {
        return "Привязать Telegram к игроку";
    }
}
