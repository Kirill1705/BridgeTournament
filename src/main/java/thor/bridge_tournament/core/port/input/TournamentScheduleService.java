package thor.bridge_tournament.core.port.input;

import thor.bridge_tournament.core.domain.movement.ScheduledBoard;
import thor.bridge_tournament.core.domain.movement.ScheduledBoard.Placement;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentChoiceDto;

import java.util.List;
import java.util.UUID;

public interface TournamentScheduleService {
    Schedule schedule(UUID directorId);

    List<TournamentChoiceDto> viewChoices(UUID userId);

    MeetingSelection meetingSelection(UUID userId, UUID tournamentId);

    List<ScheduledMeeting> findMeetings(UUID userId, UUID tournamentId, PairDto ns, PairDto ew);

    List<TemplateOption> templates(UUID directorId, UUID tournamentId, int boards);

    Edit planTemplate(UUID directorId, UUID tournamentId, int boards, UUID templateId);

    Edit planMeeting(UUID directorId, UUID tournamentId, int board, UUID ns, UUID ew, int table, Integer round);

    Edit removeSchedule(UUID directorId, UUID tournamentId);

    Edit removeMeeting(UUID directorId, UUID tournamentId, int board, UUID ns, UUID ew);

    void apply(UUID directorId, Edit edit, boolean clearAll);

    PairSwap planPairSwap(UUID directorId, UUID tournamentId, UUID first, UUID second);

    void swapPairs(UUID directorId, PairSwap swap);

    AxisChange findAxes(UUID directorId, UUID tournamentId, int board, UUID first, UUID second);

    void swapAxes(UUID directorId, AxisChange change);

    record Schedule(UUID tournamentId, String tournamentName, List<PairDto> pairs, List<PairDto> knownPairs,
                    List<ScheduledBoard> boards) {
    }

    record MeetingSelection(UUID tournamentId, List<PairDto> pairs) {
    }

    record ScheduledMeeting(int round, int table, List<Integer> boards) {
    }

    record TemplateOption(UUID id, String label, String buttonLabel, int rounds, String type, String description, String author) {
    }

    record Edit(UUID tournamentId, List<ScheduledBoard> before, List<Placement> additions,
                List<ScheduledBoard> conflicts, List<ScheduledBoard> allRemovals, int skipped, boolean repeatedOpponents,
                UUID templateId) {
    }

    record PairSwap(UUID tournamentId, PairDto first, PairDto second, List<ScheduledBoard> before,
                    List<Placement> after, int unchanged, List<String> warnings) {
    }

    record AxisChange(UUID tournamentId, int board, UUID first, UUID second, ScheduledBoard planned, ScheduledBoard recorded) {
    }
}
