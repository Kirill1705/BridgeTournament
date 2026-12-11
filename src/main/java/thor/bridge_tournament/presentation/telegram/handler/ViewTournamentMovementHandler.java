package thor.bridge_tournament.presentation.telegram.handler;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.methods.send.SendDocument;
import org.telegram.telegrambots.meta.api.objects.InputFile;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.input.TournamentScheduleService;
import thor.bridge_tournament.presentation.html.HtmlMovementCreator;
import thor.bridge_tournament.presentation.telegram.TelegramCommand;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class ViewTournamentMovementHandler implements CommandHandler {
    @Getter private final TelegramCommand command = TelegramCommand.VIEW_MOVEMENT_BY_TD;
    private final TournamentScheduleService schedules;
    private final HtmlMovementCreator creator;

    @Override
    public String getDescription() {
        return "Посмотреть всё движение";
    }

    @Override
    public Optional<UserSession> handle(Update update, TelegramClient client, UUID userId) throws TelegramApiException {
        byte[] report = creator.create(schedules.schedule(userId)).getBytes(StandardCharsets.UTF_8);
        client.execute(SendDocument.builder().chatId(TelegramUtils.getChatId(update))
                .document(new InputFile(new ByteArrayInputStream(report), "tournament-movement.html")).build());
        return Optional.empty();
    }
}
