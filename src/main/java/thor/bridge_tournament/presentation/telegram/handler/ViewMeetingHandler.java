package thor.bridge_tournament.presentation.telegram.handler;

import lombok.RequiredArgsConstructor;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.dto.tournament.TournamentChoiceDto;
import thor.bridge_tournament.core.port.input.TournamentScheduleService;
import thor.bridge_tournament.core.port.input.TournamentScheduleService.MeetingSelection;
import thor.bridge_tournament.presentation.telegram.TelegramCommand;
import thor.bridge_tournament.presentation.telegram.session.TournamentChoiceInput;
import thor.bridge_tournament.presentation.telegram.session.UserSession;
import thor.bridge_tournament.presentation.telegram.session.ViewMeetingSession;

import java.util.Optional;
import java.util.UUID;

@RequiredArgsConstructor
public class ViewMeetingHandler implements CommandHandler {
    private final TournamentScheduleService schedule;

    @Override
    public TelegramCommand getCommand() {
        return TelegramCommand.VIEW_MEETING;
    }

    @Override
    public String getDescription() {
        return "Посмотреть встречу";
    }

    @Override
    public Optional<UserSession> handle(Update update, TelegramClient client, UUID userId) throws TelegramApiException {
        return TournamentChoiceInput.open(schedule.viewChoices(userId), update, client, (choice, activeClient) -> {
            MeetingSelection selection = schedule.meetingSelection(userId, choice.map(TournamentChoiceDto::id).orElse(null));
            ViewMeetingSession session = new ViewMeetingSession(schedule, selection, userId, update);
            session.sendPrompt(activeClient);
            return session;
        });
    }
}
