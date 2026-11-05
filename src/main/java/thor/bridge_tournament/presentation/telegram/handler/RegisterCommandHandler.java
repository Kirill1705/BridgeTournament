package thor.bridge_tournament.presentation.telegram.handler;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.presentation.telegram.session.RegisterSession;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.session.UserSession;
import thor.bridge_tournament.presentation.telegram.TelegramCommand;

import java.util.Optional;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class RegisterCommandHandler implements CommandHandler{
    @Getter
    private final TelegramCommand command = TelegramCommand.REGISTER;

    private final UserIdentityService service;

    @Override
    public Optional<UserSession> handle(Update update, TelegramClient telegramClient, UUID userId) {
        User sender = TelegramUtils.getUser(update);
        RegisterSession session = new RegisterSession(update, telegramClient, service,
                new ExternalIdentity(IdentityProvider.TELEGRAM, sender.getId().toString()), sender.getUserName());
        return Optional.of(session);
    }

    @Override
    public String getDescription() {
        return "Зарегистрироваться";
    }
}
