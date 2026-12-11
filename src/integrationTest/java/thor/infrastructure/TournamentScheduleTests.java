package thor.infrastructure;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import thor.bridge_tournament.core.domain.CurrentTournamentManager;
import thor.bridge_tournament.core.domain.movement.MovementBodyNode;
import thor.bridge_tournament.core.domain.movement.ScheduledBoard;
import thor.bridge_tournament.core.domain.movement.ScheduledBoard.Placement;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.exception.TournamentNotFoundException;
import thor.bridge_tournament.core.exception.DomainConflictException;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.board.RawBoardEntry;
import thor.bridge_tournament.core.port.dto.movement.MovementDto;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.input.MovementService;
import thor.bridge_tournament.core.port.input.TournamentBoardEntryService;
import thor.bridge_tournament.core.port.input.TournamentScheduleService;
import thor.bridge_tournament.core.port.input.TournamentScheduleService.AxisChange;
import thor.bridge_tournament.core.port.input.TournamentScheduleService.Edit;
import thor.bridge_tournament.core.port.input.TournamentScheduleService.TemplateOption;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.input.TournamentService.PlayerRemoval;
import thor.bridge_tournament.core.port.input.UserService;
import thor.bridge_tournament.core.port.input.UserSettingsService;
import thor.bridge_tournament.core.port.output.repository.BoardEntryRepository;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@InfrastructureTest
public class TournamentScheduleTests {
    @Autowired private TournamentService tournaments;
    @Autowired private TournamentScheduleService scheduling;
    @Autowired private TournamentBoardEntryService results;
    @Autowired private CurrentTournamentManager current;
    @Autowired private UserService users;
    @Autowired private UserSettingsService userSettings;
    @Autowired private BoardEntryRepository entries;
    @Autowired private MovementService movements;

    @Test
    public void scheduleCanChangeIndependentlyAndClearingItPreservesTheApprovedResultWithSwappedAxes() {
        UUID director = user("Судья");
        tournaments.createTournament(director, "IMP", "Турнир");
        UUID tournament = current.getByTd(director).getUuid();
        List<PairDto> pairs = addPairs(director, 4);
        PairDto ns = pairs.get(0);
        PairDto ew = pairs.get(1);
        Edit first = scheduling.planMeeting(director, tournament, 1, ns.id(), ew.id(), 1, null);
        assertEquals(1, first.additions().getFirst().round());
        scheduling.apply(director, first, false);
        Edit second = scheduling.planMeeting(director, tournament, 1, pairs.get(2).id(), pairs.get(3).id(), 2, null);
        assertEquals(2, second.additions().getFirst().round());
        scheduling.apply(director, second, false);

        UUID viewer = ns.firstPlayer().id();
        assertThrows(TournamentNotFoundException.class, () -> scheduling.schedule(viewer));
        assertEquals(tournament, scheduling.meetingSelection(viewer, null).tournamentId());
        assertEquals(List.of(new TournamentScheduleService.ScheduledMeeting(1, 1, List.of(1))),
                scheduling.findMeetings(viewer, tournament, ns, ew));
        assertTrue(scheduling.findMeetings(viewer, tournament, ew, ns).isEmpty());

        assertEquals(TournamentStatus.CREATED, current.getByTd(director).getStatus());
        tournaments.startTournament(director, tournament);
        results.addTournamentBoardEntryByTd(director, 1, new RawBoardEntry("pass", null, null, 0),
                ns.firstPlayer().id(), ew.firstPlayer().id());
        AxisChange change = scheduling.findAxes(director, tournament, 1, ns.id(), ew.id());
        assertNotNull(change.planned());
        assertNotNull(change.recorded());
        scheduling.swapAxes(director, change);
        assertEquals(ew.id(), entries.findByTournamentId(tournament).getFirst().ns().id());

        Edit clear = scheduling.removeSchedule(director, tournament);
        assertEquals(1, clear.conflicts().size());
        scheduling.apply(director, clear, false);
        assertEquals(1, scheduling.schedule(director).boards().size());
        assertTrue(scheduling.schedule(director).boards().getFirst().played());
        assertEquals(ew.id(), scheduling.schedule(director).boards().getFirst().placement().ns());
        tournaments.setPreliminaryResultsStatus(director);
        tournaments.finishTournament(director);
        assertEquals("Турнир", scheduling.schedule(director).tournamentName());
        assertEquals(1, scheduling.schedule(director).boards().size());
    }

    @Test
    public void catalogIncludesOnlyGlobalTemplatesAndThoseFromTheCurrentTournamentDirectors() {
        UUID judge = user("Судья");
        UUID otherJudge = user("Помощник");
        UUID outside = user("Посторонний");
        tournaments.createTournament(judge, "MP", "Клуб");
        tournaments.addTournamentDirector(judge, otherJudge);
        addPairs(judge, 2);
        UUID tournament = current.getByTd(judge).getUuid();
        MovementDto template = new MovementDto("howell", 1, 2, List.of(new MovementBodyNode(1, 2, 1, 1, 0)));
        movements.addMovementTemplate(null, "Администратор", "Общий шаблон", template);
        movements.addMovementTemplate(otherJudge, "Шаблон помощника", template);
        movements.addMovementTemplate(outside, "Чужой шаблон", template);

        List<String> options = scheduling.templates(judge, tournament, 2).stream().map(TemplateOption::label).toList();
        assertTrue(options.stream().anyMatch(label -> label.contains("Общий шаблон") && label.contains("Администратор")));
        assertTrue(options.stream().anyMatch(label -> label.contains("Шаблон помощника") && label.contains("Помощник")));
        assertFalse(options.stream().anyMatch(label -> label.contains("Чужой шаблон")));
        assertFalse(current.getByTd(judge).hasSchedule());
    }

    @Test
    public void templateSkipsApprovedBoardsAndOnlyClearsTheConflictingDraftWhenRequested() {
        UUID director = user("Судья");
        tournaments.createTournament(director, "IMP", "Турнир");
        UUID tournament = current.getByTd(director).getUuid();
        List<PairDto> pairs = addPairs(director, 2);
        PairDto ns = pairs.getFirst();
        PairDto ew = pairs.getLast();
        UUID author = ns.firstPlayer().id();
        scheduling.apply(director, scheduling.planMeeting(director, tournament, 2, ns.id(), ew.id(), 2, 2), false);
        scheduling.apply(director, scheduling.planMeeting(director, tournament, 9, ns.id(), ew.id(), 3, 3), false);
        tournaments.startTournament(director, tournament);
        RawBoardEntry pass = new RawBoardEntry("pass", null, null, 0);
        UUID approved = results.addTournamentBoardEntryByTd(director, 1, pass, author, ew.firstPlayer().id()).entryId();
        for (UserDto opponent : List.of(ew.firstPlayer(), ew.secondPlayer())) {
            userSettings.setSetting(opponent.id(), "REQUEST_RESULT_CONFIRMATION", "true");
        }
        UUID draft = results.addTournamentBoardEntryForPlayer(author, 2, pass, null).entryId();
        movements.addMovementTemplate(director, "Проверка конфликта",
                new MovementDto("howell", 1, 2, List.of(new MovementBodyNode(1, 2, 1, 1, 0))));
        UUID template = scheduling.templates(director, tournament, 2).stream()
                .filter(option -> option.label().contains("Проверка конфликта")).findFirst().orElseThrow().id();

        Edit proposal = scheduling.planTemplate(director, tournament, 2, template);
        assertEquals(1, proposal.skipped());
        assertEquals(List.of(draft), proposal.conflicts().stream().map(board -> board.entryId()).toList());
        assertEquals(2, proposal.allRemovals().size());
        scheduling.apply(director, proposal, false);

        assertEquals(List.of(approved), entries.findByTournamentId(tournament).stream().map(entry -> entry.id()).toList());
        assertEquals(List.of(1, 2, 9), scheduling.schedule(director).boards().stream()
                .map(board -> board.placement().board()).sorted().toList());
        assertTrue(entries.findByIdForUpdate(draft).isEmpty());
    }

    @Test
    public void confirmedPairRemovalClearsOnlyUnplayedAssignmentsAndRechecksTheWarning() {
        UUID director = user("Судья");
        tournaments.createTournament(director, "IMP", "Выбывание пары");
        UUID tournament = current.getByTd(director).getUuid();
        List<PairDto> pairs = addPairs(director, 4);
        PairDto ns = pairs.get(0);
        PairDto ew = pairs.get(1);
        for (int board : List.of(1, 2, 3)) {
            scheduling.apply(director, scheduling.planMeeting(director, tournament, board, ns.id(), ew.id(), 1, 1), false);
        }
        scheduling.apply(director, scheduling.planMeeting(director, tournament, 4, pairs.get(2).id(), pairs.get(3).id(), 2, 1), false);
        tournaments.startTournament(director, tournament);
        UUID north = ns.firstPlayer().id();
        UUID east = ew.firstPlayer().id();
        RawBoardEntry pass = new RawBoardEntry("pass", null, null, 0);
        UUID approved = results.addTournamentBoardEntryByTd(director, 1, pass, north, east).entryId();
        userSettings.setSetting(east, "REQUEST_RESULT_CONFIRMATION", "true");
        UUID draft = results.addTournamentBoardEntryForPlayer(north, 2, pass, null).entryId();

        PlayerRemoval preview = tournaments.previewPlayerRemoval(director, east);
        assertEquals(List.of(3), preview.unplayed().stream().map(Placement::board).toList());
        scheduling.apply(director, scheduling.planMeeting(director, tournament, 5, ew.id(), ns.id(), 1, 2), false);
        assertThrows(DomainConflictException.class, () -> tournaments.removePlayer(director, preview));

        PlayerRemoval updated = tournaments.previewPlayerRemoval(director, east);
        assertEquals(List.of(3, 5), updated.unplayed().stream().map(Placement::board).sorted().toList());
        assertEquals(2, tournaments.removePlayer(director, updated).size());
        List<ScheduledBoard> remaining = scheduling.schedule(director).boards();
        assertEquals(List.of(1, 2, 4), remaining.stream().map(row -> row.placement().board()).sorted().toList());
        assertTrue(remaining.stream().anyMatch(row -> approved.equals(row.entryId()) && row.played()));
        assertTrue(remaining.stream().anyMatch(row -> draft.equals(row.entryId()) && row.draft()));
    }

    private List<PairDto> addPairs(UUID director, int count) {
        for (int index = 0; index < count; index++) {
            tournaments.addPair(director, user("Первый"), user("Второй"));
        }
        return tournaments.getAllPlayers(director).pairs();
    }

    private UUID user(String name) {
        return users.register(new UserDto(null, null, name, "Тестовый", 5d));
    }
}
