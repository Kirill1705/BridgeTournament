package thor.bridge_tournament.presentation.telegram.session;

import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.core.port.input.UserService;
import thor.bridge_tournament.presentation.telegram.session.state.register.NameRegisterState;
import thor.bridge_tournament.presentation.telegram.session.state.register.RegisterStateData;

import java.util.function.Consumer;

public class RegisterSession extends AbstractSessionWithState<RegisterStateData> {
    private final Consumer<UserDto> register;
    private final String username;
    private boolean registered;

    public RegisterSession(Update update, TelegramClient client, UserIdentityService service, ExternalIdentity identity, String username) {
        this(update, client, profile -> service.register(identity, profile), username);
    }

    public RegisterSession(Update update, TelegramClient client, UserService service) {
        this(update, client, service::register, null);
    }

    private RegisterSession(Update update, TelegramClient client, Consumer<UserDto> register, String username) {
        this(update, client, register, username, false);
    }

    private RegisterSession(Update update, TelegramClient client, Consumer<UserDto> register, String username, boolean partner) {
        super(new NameRegisterState(), update, client, new RegisterStateData(partner));
        this.register = register;
        this.username = username;
    }

    /** Reuses the profile form; the enclosing join session saves the profile and pair together. */
    public static RegisterSession forPartner(Update update, TelegramClient client, Consumer<UserDto> register) {
        return new RegisterSession(update, client, register, null, true);
    }

    @Override
    protected void finishInteractiveChain(long chatId, TelegramClient client) throws TelegramApiException {
        if (!registered) {
            register.accept(new UserDto(null, username, getData().getName(), getData().getSurname(), getData().getSportCategory()));
            registered = true;
        }
        if (getData().isPartner()) {
            return;
        }
        SendMessage message = SendMessage.builder()
                .chatId(chatId)
                .text("Успешная регистрация")
                .build();
        client.execute(message);
    }
}
