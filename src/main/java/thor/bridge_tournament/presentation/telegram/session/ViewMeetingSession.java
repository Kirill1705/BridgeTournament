package thor.bridge_tournament.presentation.telegram.session;

import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.input.TournamentScheduleService;
import thor.bridge_tournament.core.port.input.TournamentScheduleService.MeetingSelection;
import thor.bridge_tournament.core.port.input.TournamentScheduleService.ScheduledMeeting;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;
import thor.bridge_tournament.presentation.telegram.session.state.tournament.PairSelectionInput;
import thor.bridge_tournament.presentation.telegram.session.state.tournament.SelectionButtons;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

public class ViewMeetingSession implements UserSession {
    private final TournamentScheduleService schedule;
    private final MeetingSelection selection;
    private final UUID userId;
    private final long telegramId;
    private final long chatId;
    private PairSelectionInput input = new PairSelectionInput();
    private PairDto ns;

    public ViewMeetingSession(TournamentScheduleService schedule, MeetingSelection selection, UUID userId, Update opened) {
        this.schedule = schedule;
        this.selection = selection;
        this.userId = userId;
        this.telegramId = TelegramUtils.getUser(opened).getId();
        this.chatId = TelegramUtils.getChatId(opened);
    }

    public void sendPrompt(TelegramClient client) throws TelegramApiException {
        input.sendInfo(client, chatId, ns == null ? "Выберите пару NS." : "Выберите пару EW.", pairs());
    }

    @Override
    public boolean handleMessage(Update update, TelegramClient client) {
        if (TelegramUtils.getUser(update).getId() != telegramId || TelegramUtils.getChatId(update) != chatId) return false;
        try {
            SelectionButtons.Selection<PairDto> chosen = input.handle(update, client, pairs());
            if (chosen.cancelled()) return true;
            if (chosen.value() != null) {
                if (ns != null) {
                    sendMeetings(client, chosen.value());
                    return true;
                }
                ns = chosen.value();
                input = new PairSelectionInput();
            }
            sendPrompt(client);
            return false;
        } catch (TelegramApiException error) {
            throw new RuntimeException(error);
        }
    }

    private List<PairDto> pairs() {
        return ns == null ? selection.pairs() : selection.pairs().stream().filter(pair -> !pair.id().equals(ns.id())).toList();
    }

    private void sendMeetings(TelegramClient client, PairDto ew) throws TelegramApiException {
        List<ScheduledMeeting> meetings = schedule.findMeetings(userId, selection.tournamentId(), ns, ew);
        if (meetings.isEmpty()) {
            TournamentMessages.send(client, chatId, "В расписании нет встреч с такими парами на выбранных осях.");
            return;
        }
        List<String> lines = new ArrayList<>();
        lines.add("NS: " + fullPair(ns));
        lines.add("EW: " + fullPair(ew));
        for (ScheduledMeeting meeting : meetings) {
            lines.add("\nТур " + meeting.round() + ", стол " + meeting.table());
            lines.add("Сдачи: " + meeting.boards().stream().map(String::valueOf).collect(Collectors.joining(", ")));
        }
        TournamentMessages.sendLines(client, chatId, lines);
    }

    private String fullPair(PairDto pair) {
        return TournamentMessages.user(pair.firstPlayer()) + " — " + TournamentMessages.user(pair.secondPlayer());
    }
}
