package thor.infrastructure;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import thor.bridge_tournament.core.domain.CurrentTournamentManager;
import thor.bridge_tournament.core.domain.movement.MovementBodyNode;
import thor.bridge_tournament.core.domain.movement.ScheduledBoard;
import thor.bridge_tournament.core.domain.movement.ScheduledBoard.Placement;
import thor.bridge_tournament.core.domain.tournament.TournamentNode;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.exception.TournamentNotFoundException;
import thor.bridge_tournament.core.exception.DomainConflictException;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.exception.ResourceNotFoundException;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.board.RawBoardEntry;
import thor.bridge_tournament.core.port.dto.movement.MovementDto;
import thor.bridge_tournament.core.port.dto.movement.MovementTemplateSummaryDto;
import thor.bridge_tournament.core.port.dto.movement.PairMovementEntryDto;
import thor.bridge_tournament.core.port.dto.movement.PairMovementNextRoundInfo;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.input.MovementService;
import thor.bridge_tournament.core.port.input.TournamentBoardEntryService;
import thor.bridge_tournament.core.port.input.TournamentScheduleService;
import thor.bridge_tournament.core.port.input.TournamentScheduleService.AxisChange;
import thor.bridge_tournament.core.port.input.TournamentScheduleService.Edit;
import thor.bridge_tournament.core.port.input.TournamentScheduleService.PairSwap;
import thor.bridge_tournament.core.port.input.TournamentScheduleService.TemplateOption;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.input.TournamentService.PlayerRemoval;
import thor.bridge_tournament.core.port.input.UserService;
import thor.bridge_tournament.core.port.input.UserSettingsService;
import thor.bridge_tournament.core.port.output.repository.BoardEntryRepository;
import thor.bridge_tournament.core.port.output.repository.TournamentNodeRepository;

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
    @Autowired private TournamentNodeRepository nodes;

    @Test
    public void automaticPlanningReusesTheEarliestCompatibleExistingRoundAndAppendsToItsMeeting() {
        UUID director = user("Судья");
        tournaments.createTournament(director, "MP", "Неполное расписание");
        UUID tournament = current.getByTd(director).getUuid();
        List<PairDto> pairs = addPairs(director, 4);
        PairDto ns = pairs.get(0);
        PairDto ew = pairs.get(1);
        scheduling.apply(director, scheduling.planMeeting(director, tournament, 1, ns.id(), ew.id(), 1, 4), false);
        scheduling.apply(director, scheduling.planMeeting(director, tournament, 2, pairs.get(2).id(), pairs.get(3).id(), 1, 2), false);

        Edit anotherBoard = scheduling.planMeeting(director, tournament, 3, ns.id(), ew.id(), 1, null);
        assertEquals(4, anotherBoard.additions().getFirst().round());
        scheduling.apply(director, anotherBoard, false);
        List<ScheduledBoard> meeting = scheduling.schedule(director).boards().stream()
                .filter(row -> row.placement().round() == 4).toList();
        assertEquals(List.of(1, 3), meeting.stream().map(row -> row.placement().board()).toList());
        assertEquals(1L, meeting.stream().map(ScheduledBoard::meetingId).distinct().count());
        assertTrue(scheduling.planMeeting(director, tournament, 3, ns.id(), ew.id(), 1, null).additions().isEmpty());
        assertThrows(DomainConflictException.class,
                () -> scheduling.planMeeting(director, tournament, 3, ns.id(), pairs.get(2).id(), 1, null));

        Edit newRound = scheduling.planMeeting(director, tournament, 4, ns.id(), pairs.get(2).id(), 1, null);
        assertEquals(1, newRound.additions().getFirst().round());
        assertTrue(newRound.conflicts().isEmpty());
    }

    @Test
    public void templateAppendsBoardsToAnExistingMeetingWithoutChangingItsResultOrWithdrawal() {
        UUID director = user("Судья");
        tournaments.createTournament(director, "MP", "Шаблон поверх расписания");
        UUID tournament = current.getByTd(director).getUuid();
        addPairs(director, 2);
        movements.addMovementTemplate(director, "Один тур",
                new MovementDto("howell", 1, 2, List.of(new MovementBodyNode(1, 2, 1, 1, 0))));
        UUID template = scheduling.templates(director, tournament, 3).stream()
                .filter(option -> option.label().contains("Один тур")).findFirst().orElseThrow().id();
        Placement slot = scheduling.planTemplate(director, tournament, 3, template).additions().getFirst();
        for (int board : List.of(1, 2)) {
            scheduling.apply(director, scheduling.planMeeting(director, tournament, board, slot.ns(), slot.ew(), 1, 1), false);
        }
        tournaments.startTournament(director, tournament);
        PairDto ns = scheduling.schedule(director).pairs().stream().filter(pair -> pair.id().equals(slot.ns())).findFirst().orElseThrow();
        UUID author = ns.firstPlayer().id();
        UUID entry = results.addTournamentBoardEntryForPlayer(author, 1, new RawBoardEntry("pass", null, null, 0), null).entryId();
        assertFalse(movements.withdrawBoard(director, author, 2, null));

        scheduling.apply(director, scheduling.planTemplate(director, tournament, 3, template), false);
        List<ScheduledBoard> rows = scheduling.schedule(director).boards();
        assertEquals(List.of(1, 2, 3), rows.stream().map(row -> row.placement().board()).toList());
        assertEquals(1L, rows.stream().map(ScheduledBoard::meetingId).distinct().count());
        assertEquals(entry, rows.getFirst().entryId());
        assertTrue(rows.get(1).withdrawn());
        assertEquals(List.of(3), movements.getMovementNextRound(author).dealsNotPlayed());
    }

    @Test
    public void previouslySeparatedBoardsAreGroupedAndAllPendingBoardsOfTheSameRoundAreOffered() {
        UUID director = user("Судья");
        tournaments.createTournament(director, "MP", "Старые назначения");
        UUID tournament = current.getByTd(director).getUuid();
        List<PairDto> pairs = addPairs(director, 2);
        PairDto ns = pairs.getFirst();
        PairDto ew = pairs.getLast();
        nodes.addNodes(List.of(
                new TournamentNode(null, tournament, 1, 0, List.of(2), ns, ew),
                new TournamentNode(null, tournament, 1, 0, List.of(1), ns, ew),
                new TournamentNode(null, tournament, 1, 0, List.of(3), ew, ns),
                new TournamentNode(null, tournament, 2, 0, List.of(4), ns, ew)));
        tournaments.startTournament(director, tournament);

        UUID author = ns.firstPlayer().id();
        List<PairMovementEntryDto> card = movements.getMovementCard(author);
        assertEquals(List.of(List.of(1, 2), List.of(3), List.of(4)),
                card.stream().map(PairMovementEntryDto::boards).sorted(java.util.Comparator.comparing(List::getFirst)).toList());
        PairMovementNextRoundInfo next = movements.getMovementNextRound(author);
        assertEquals(List.of(1, 2, 3), next.dealsNotPlayed());
        assertEquals(1, next.additionalMeetings().size());
        assertTrue(movements.getMovementCardByTd(director, author).containsAll(card));
    }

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
    public void personalCatalogIsRestrictedToItsOwnerAndPreservesExplicitTables() {
        UUID owner = user("Автор");
        UUID other = user("Другой");
        MovementDto sparse = new MovementDto("team_round_robin", 2, 4,
                List.of(new MovementBodyNode(1, 3, 1, 1, 1), new MovementBodyNode(4, 2, 1, 2, 1)));
        movements.addMovementTemplate(owner, "Свой шаблон", sparse);
        movements.addMovementTemplate(other, "Чужой шаблон", sparse);
        movements.addMovementTemplate(null, "Общий шаблон", sparse);

        List<MovementTemplateSummaryDto> saved = movements.getPersonalTemplates(owner);
        assertEquals(List.of("Свой шаблон"), saved.stream().map(MovementTemplateSummaryDto::description).toList());
        UUID templateId = saved.getFirst().id();
        assertEquals(sparse, movements.getPersonalTemplate(owner, templateId).movement());
        assertThrows(ResourceNotFoundException.class, () -> movements.getPersonalTemplate(other, templateId));
        assertTrue(movements.getPersonalTemplates(null).isEmpty());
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
    public void swapSplitsStartedMeetingPreservesEntriesAndMovesOnlyUnscoredBoardsInBothDirections() {
        UUID director = user("Судья");
        tournaments.createTournament(director, "IMP", "Обмен в начатом туре");
        UUID tournament = current.getByTd(director).getUuid();
        List<PairDto> pairs = addPairs(director, 4);
        PairDto first = pairs.get(0);
        PairDto second = pairs.get(1);
        PairDto east = pairs.get(2);
        PairDto north = pairs.get(3);
        for (int board : List.of(1, 2, 3)) {
            scheduling.apply(director, scheduling.planMeeting(director, tournament, board, first.id(), east.id(), 1, 1), false);
        }
        scheduling.apply(director, scheduling.planMeeting(director, tournament, 4, north.id(), second.id(), 2, 1), false);
        scheduling.apply(director, scheduling.planMeeting(director, tournament, 5, first.id(), second.id(), 1, 2), false);
        tournaments.startTournament(director, tournament);
        UUID author = first.firstPlayer().id();
        UUID opponent = east.firstPlayer().id();
        RawBoardEntry pass = new RawBoardEntry("pass", null, null, 0);
        results.addTournamentBoardEntryByTd(director, 1, pass, author, opponent);
        movements.withdrawBoard(director, author, 3, null);
        assertThrows(DomainValidationException.class, () -> scheduling.planPairSwap(director, tournament, first.id(), first.id()));
        assertThrows(DomainConflictException.class, () -> scheduling.planPairSwap(director, tournament, first.id(), UUID.randomUUID()));
        PairSwap stale = scheduling.planPairSwap(director, tournament, first.id(), second.id());
        userSettings.setSetting(opponent, "REQUEST_RESULT_CONFIRMATION", "true");
        results.addTournamentBoardEntryForPlayer(author, 2, pass, null);
        List<ScheduledBoard> original = scheduling.schedule(director).boards();
        assertTrue(original.get(0).played());
        assertTrue(original.get(1).draft());
        assertThrows(DomainConflictException.class, () -> scheduling.swapPairs(director, stale));
        assertEquals(original, scheduling.schedule(director).boards());

        PairSwap swap = scheduling.planPairSwap(director, tournament, first.id(), second.id());
        assertEquals(2, swap.unchanged());
        assertFalse(swap.warnings().isEmpty());
        assertEquals(List.of(new Placement(3, 1, 0, second.id(), east.id(), false),
                new Placement(4, 1, 1, north.id(), first.id(), false),
                new Placement(5, 2, 0, second.id(), first.id(), false)), swap.after());
        scheduling.swapPairs(director, swap);
        List<ScheduledBoard> rows = scheduling.schedule(director).boards();
        assertEquals(5, rows.size());
        assertTrue(rows.containsAll(original.subList(0, 2)));
        assertEquals(swap.after(), rows.stream().filter(row -> row.entryId() == null).map(ScheduledBoard::placement).toList());
        assertTrue(rows.stream().anyMatch(row -> row.placement().board() == 3 && row.withdrawn()));
        // Pending confirmation still appears in the player's card at the original table.
        assertEquals(List.of(2, 4), movements.getMovementNextRound(author).dealsNotPlayed());
        assertTrue(nodes.findNode(author, tournament, 3).isEmpty());
        assertEquals(east.id(), nodes.findNode(second.firstPlayer().id(), tournament, 3).orElseThrow().ew().id());

        scheduling.swapPairs(director, scheduling.planPairSwap(director, tournament, first.id(), second.id()));
        List<ScheduledBoard> restored = scheduling.schedule(director).boards();
        assertEquals(original.stream().map(ScheduledBoard::placement).toList(), restored.stream().map(ScheduledBoard::placement).toList());
        assertEquals(original.subList(0, 3), restored.subList(0, 3));
    }

    @Test
    public void swapCannotAssignTheSameBoardTwiceEvenWhenOneResultIsOnlyADraft() {
        UUID director = user("Судья");
        tournaments.createTournament(director, "IMP", "Конфликт сдач");
        UUID tournament = current.getByTd(director).getUuid();
        List<PairDto> pairs = addPairs(director, 4);
        PairDto first = pairs.get(0);
        PairDto second = pairs.get(1);
        scheduling.apply(director, scheduling.planMeeting(director, tournament, 1, first.id(), pairs.get(2).id(), 1, 1), false);
        scheduling.apply(director, scheduling.planMeeting(director, tournament, 1, second.id(), pairs.get(3).id(), 1, 2), false);
        tournaments.startTournament(director, tournament);
        userSettings.setSetting(pairs.get(2).firstPlayer().id(), "REQUEST_RESULT_CONFIRMATION", "true");
        results.addTournamentBoardEntryForPlayer(first.firstPlayer().id(), 1, new RawBoardEntry("pass", null, null, 0), null);
        List<ScheduledBoard> original = scheduling.schedule(director).boards();
        DomainConflictException conflict = assertThrows(DomainConflictException.class,
                () -> scheduling.planPairSwap(director, tournament, first.id(), second.id()));
        assertTrue(conflict.getMessage().contains("№ 1"));
        assertTrue(conflict.getMessage().contains("черновик"));
        assertEquals(original, scheduling.schedule(director).boards());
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
