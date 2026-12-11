package thor.bridge_tournament.presentation.telegram.handler;

import lombok.Getter;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.input.MovementService;
import thor.bridge_tournament.presentation.telegram.TelegramAdminAccess;
import thor.bridge_tournament.presentation.telegram.TelegramCommand;
import thor.bridge_tournament.presentation.telegram.TelegramFileUtils;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;
import thor.bridge_tournament.presentation.telegram.session.AddMovementSession;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

@Component
public class AddMovementHandler extends AdminCommandHandler {
    @Getter
    private final TelegramCommand command = TelegramCommand.ADD_MOVEMENT;
    private final TelegramFileUtils fileUtils;
    private final MovementService movements;

    public AddMovementHandler(TelegramAdminAccess admins, TelegramFileUtils fileUtils, MovementService movements) {
        super(admins);
        this.fileUtils = fileUtils;
        this.movements = movements;
    }

    @Override
    protected UserSession createSession(Update update, TelegramClient client) {
        User actor = TelegramUtils.getUser(update);
        String first = actor.getFirstName() == null ? "" : actor.getFirstName();
        String last = actor.getLastName() == null ? "" : actor.getLastName();
        String name = (first + " " + last).replaceAll("[\\p{Cntrl}]+", " ").strip();
        String author = name.isEmpty() ? "Администратор" : TournamentMessages.shorten(name, 100);
        return AddMovementSession.open(movements, fileUtils, null, author, update, client);
    }

    @Override
    public String getDescription() {
        return "Добавить общий шаблон движения";
    }
}
