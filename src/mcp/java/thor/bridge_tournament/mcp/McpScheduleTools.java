package thor.bridge_tournament.mcp;

import io.modelcontextprotocol.server.McpStatelessServerFeatures.SyncToolSpecification;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import thor.bridge_tournament.core.domain.movement.ScheduledBoard;
import thor.bridge_tournament.core.domain.movement.ScheduledBoard.Placement;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.input.TournamentScheduleService;
import thor.bridge_tournament.core.port.input.TournamentScheduleService.AxisChange;
import thor.bridge_tournament.core.port.input.TournamentScheduleService.Edit;
import thor.bridge_tournament.core.port.input.TournamentScheduleService.PairSwap;
import thor.bridge_tournament.core.port.input.TournamentScheduleService.Schedule;
import thor.bridge_tournament.core.port.input.TournamentScheduleService.ScheduledMeeting;
import thor.bridge_tournament.core.service.access.TournamentOperationsAccess;
import thor.bridge_tournament.core.service.access.TournamentOperationsAccess.Role;
import thor.bridge_tournament.core.service.access.TournamentOperationsPlans.Preview;
import thor.bridge_tournament.mcp.McpToolCatalog.Field;
import thor.bridge_tournament.mcp.McpToolCatalog.Parameters;
import thor.bridge_tournament.mcp.McpToolCatalog.ToolError;
import thor.bridge_tournament.mcp.write.McpMutationSource;
import thor.bridge_tournament.presentation.html.HtmlMovementCreator;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static thor.bridge_tournament.core.service.access.TournamentOperationsPlans.pairName;
import static thor.bridge_tournament.mcp.McpQueryTools.BOARD;
import static thor.bridge_tournament.mcp.McpQueryTools.BOARD_NUMBER;
import static thor.bridge_tournament.mcp.McpQueryTools.TOURNAMENT;
import static thor.bridge_tournament.mcp.McpQueryTools.TOURNAMENT_ID;
import static thor.bridge_tournament.mcp.McpToolCatalog.*;

@Component
@Profile(McpApplication.PROFILE)
public record McpScheduleTools(TournamentScheduleService schedules, TournamentOperationsAccess access,
                               HtmlMovementCreator html) implements McpExtendedCatalog, McpMutationSource {
    private static final String NS = "ns_pair_id";
    private static final String EW = "ew_pair_id";
    private static final String BOARD_COUNT = "board_count";
    private static final String TEMPLATE = "template_id";
    private static final String TABLE = "table_number";
    private static final String ROUND = "round_number";
    private static final String POLICY = "conflict_policy";
    private static final String CLEAR_CONFLICTING = "clear_conflicting";
    private static final String CLEAR_ALL = "clear_all";
    private static final String FIRST_PAIR = "first_pair_id";
    private static final String ACCEPT_WARNINGS = "accept_warnings";
    private static final String SECOND_PAIR = "second_pair_id";
    private static final Field NS_ID = uuid(NS, true);
    private static final Field EW_ID = uuid(EW, true);
    private static final Field BOARD_COUNT_FIELD = required(BOARD_COUNT, "integer");
    private static final Field CONFLICT_POLICY = choice(POLICY, false, CLEAR_CONFLICTING, CLEAR_ALL);

    @Override
    public List<SyncToolSpecification> tools() {
        return List.of(
                read("list_movement_templates", "Подходящие общие и личные шаблоны судей турнира по числу сдач.",
                        (actor, args) -> access.asDirector(actor, args.id(TOURNAMENT), false,
                                () -> Map.of("templates", schedules.templates(actor, args.id(TOURNAMENT), args.number(BOARD_COUNT)))),
                        TOURNAMENT_ID, BOARD_COUNT_FIELD),
                read("get_tournament_schedule", "Полное расписание турнира для судьи, включая сыгранные встречи. JSON или HTML.",
                        this::schedule, TOURNAMENT_ID, choice("format", false, "json", "html")),
                read("find_scheduled_meetings", "Назначенные встречи выбранных пар на осях NS и EW.",
                        (actor, args) -> access.withDirectorTarget(actor, args.id(TOURNAMENT), () -> meetings(actor, args)),
                        TOURNAMENT_ID, NS_ID, EW_ID));
    }

    @Override
    public List<Action> actions() {
        return List.of(
                action("plan_tournament_movement",
                        "Запланировать движение по шаблону. При конфликте можно очистить конфликтующие или все остальные назначения. "
                                + "Утверждённые результаты сохраняются.",
                        (actor, args, lock) -> editPreview(args, schedules.planTemplate(actor, args.id(TOURNAMENT),
                                args.number(BOARD_COUNT), args.id(TEMPLATE))), this::apply,
                        TOURNAMENT_ID, BOARD_COUNT_FIELD, uuid(TEMPLATE, true), CONFLICT_POLICY),
                action("clear_tournament_schedule", "Удалить запланированные назначения. Утверждённые результаты сохраняются.",
                        (actor, args, lock) -> editPreview(args, schedules.removeSchedule(actor, args.id(TOURNAMENT))),
                        this::apply, TOURNAMENT_ID),
                action("add_scheduled_meeting",
                        "Назначить сдачу парам NS и EW. Столы нумеруются с 1. Без номера тура выбирается самый ранний подходящий тур "
                                + "из существующих. Если все заняты, используется первый свободный номер.",
                        (actor, args, lock) -> editPreview(args, schedules.planMeeting(actor, args.id(TOURNAMENT),
                                args.number(BOARD), args.id(NS), args.id(EW), args.number(TABLE),
                                args.value(ROUND) == null ? null : args.number(ROUND))), this::apply,
                        TOURNAMENT_ID, BOARD_NUMBER, NS_ID, EW_ID, required(TABLE, "integer"),
                        optional(ROUND, "integer"), CONFLICT_POLICY),
                action("remove_scheduled_meeting", "Снять конкретную сдачу со встречи двух пар в расписании.",
                        (actor, args, lock) -> editPreview(args, schedules.removeMeeting(actor, args.id(TOURNAMENT),
                                args.number(BOARD), args.id(NS), args.id(EW))), this::apply,
                        TOURNAMENT_ID, BOARD_NUMBER, NS_ID, EW_ID),
                action("swap_movement_pairs", "Поменять две пары местами в оставшемся расписании, сохранив результаты и черновики. "
                                + "Сначала выполните preview_change. При предупреждениях покажите их судье и после согласия "
                                + "повторите с accept_warnings=true.",
                        this::pairSwapPreview, this::swapPairs, TOURNAMENT_ID, uuid(FIRST_PAIR, true), uuid(SECOND_PAIR, true),
                        optional(ACCEPT_WARNINGS, "boolean")),
                action("swap_board_axes", "Поменять NS и EW в назначении на сдачу, утверждённом результате или в обоих.",
                        this::axisPreview, (actor, args, detail) -> {
                            AxisChange change = (AxisChange) detail;
                            schedules.swapAxes(actor, change);
                            return axisResult(change);
                        }, TOURNAMENT_ID, BOARD_NUMBER, uuid(FIRST_PAIR, true), uuid(SECOND_PAIR, true)));
    }

    private Object schedule(UUID actor, Parameters args) {
        Schedule schedule = access.asDirector(actor, args.id(TOURNAMENT), false, () -> schedules.schedule(actor));
        if ("html".equals(args.text("format", "json"))) return Map.of("format", "html", "html", html.create(schedule));
        List<Assignment> assignments = schedule.boards().stream().filter(board -> board.placement().round() > 0)
                .map(Assignment::from).toList();
        return Map.of("tournament_id", schedule.tournamentId(), "name", schedule.tournamentName(),
                "pairs", schedule.knownPairs(), "assignments", assignments);
    }

    private Object meetings(UUID actor, Parameters args) {
        UUID id = args.id(TOURNAMENT);
        return access.readSelected(actor, id, Role.PARTICIPANT, () -> {
            List<PairDto> pairs = schedules.meetingSelection(actor, id).pairs();
            PairDto ns = findPair(pairs, args.id(NS));
            PairDto ew = findPair(pairs, args.id(EW));
            if (ns.id().equals(ew.id())) throw new ToolError("INVALID_ARGUMENT", "Укажите две разные пары.");
            List<ScheduledMeeting> meetings = schedules.findMeetings(actor, id, ns, ew);
            return Map.of("ns", ns, "ew", ew, "meetings", meetings);
        });
    }

    private static PairDto findPair(List<PairDto> pairs, UUID id) {
        return pairs.stream().filter(pair -> id.equals(pair.id())).findFirst()
                .orElseThrow(() -> new ToolError("PAIR_UNAVAILABLE", "Пара не найдена в этом турнире."));
    }

    private static Preview editPreview(Parameters args, Edit edit) {
        List<ScheduledBoard> removals = removals(args, edit);
        long drafts = removals.stream().filter(ScheduledBoard::draft).count();
        String summary = "Новые назначения: " + edit.additions().size() + ". Удаляемые назначения: " + removals.size() + ".";
        if (edit.additions().size() == 1) {
            Placement slot = edit.additions().getFirst();
            summary += " Сдача " + slot.board() + ", тур " + slot.round() + ", стол " + (slot.table() + 1) + ".";
        }
        if (drafts > 0) summary += " Вместе с назначениями будут удалены черновики результатов: " + drafts + ".";
        if (edit.skipped() > 0) summary += " Пропущено из-за утверждённых результатов: " + edit.skipped() + ".";
        if (edit.repeatedOpponents()) summary += " Некоторые пары встретятся повторно в других турах.";
        if (!edit.conflicts().equals(edit.allRemovals()) && hasConflicts(edit)) {
            summary += " При очистке только конфликтов удалится " + edit.conflicts().size()
                    + ", при очистке всех остальных назначений — " + edit.allRemovals().size() + ".";
        }
        return new Preview(!removals.isEmpty() || hasConflicts(edit) || edit.repeatedOpponents(), summary, List.of(edit), edit);
    }

    private Object apply(UUID actor, Parameters args, Object detail) {
        Edit edit = (Edit) detail;
        List<ScheduledBoard> removals = removals(args, edit);
        schedules.apply(actor, edit, clearAll(args, edit));
        return Map.of("added", edit.additions().stream().map(Assignment::from).toList(), "removed", removals.size(),
                "removed_drafts", removals.stream().filter(ScheduledBoard::draft).count(),
                "skipped_approved_conflicts", edit.skipped(), "repeated_opponents", edit.repeatedOpponents());
    }

    private static List<ScheduledBoard> removals(Parameters args, Edit edit) {
        return clearAll(args, edit) ? edit.allRemovals() : edit.conflicts();
    }

    private static boolean clearAll(Parameters args, Edit edit) {
        return hasConflicts(edit) && CLEAR_ALL.equals(args.text(POLICY, CLEAR_CONFLICTING));
    }

    private static boolean hasConflicts(Edit edit) {
        return !edit.conflicts().isEmpty() || edit.skipped() > 0;
    }

    private Preview pairSwapPreview(UUID actor, Parameters args, boolean lock) {
        PairSwap swap = schedules.planPairSwap(actor, args.id(TOURNAMENT), args.id(FIRST_PAIR), args.id(SECOND_PAIR));
        String summary = "Поменять пары " + pairName(swap.first()) + " и " + pairName(swap.second()) + " местами в расписании. "
                + "Изменится назначений: " + swap.after().size() + ". Останется без изменений: " + swap.unchanged()
                + ". Результаты и черновики сохранятся.";
        if (!swap.warnings().isEmpty()) summary += " " + String.join(" ", swap.warnings());
        if (!swap.warnings().isEmpty() && !args.bool(ACCEPT_WARNINGS, false)) {
            summary += " После согласия судьи повторите с accept_warnings=true.";
            if (lock) throw new ToolError("SWAP_WARNINGS", summary);
            return new Preview(false, summary, List.of(swap), swap);
        }
        return new Preview(true, summary, List.of(swap), swap);
    }

    private Object swapPairs(UUID actor, Parameters args, Object detail) {
        PairSwap swap = (PairSwap) detail;
        schedules.swapPairs(actor, swap);
        Set<Placement> changed = Set.copyOf(swap.after());
        List<Assignment> assignments = schedules.schedule(actor).boards().stream()
                .filter(row -> changed.contains(row.placement())).map(Assignment::from).toList();
        return Map.of("assignments", assignments, "unchanged", swap.unchanged(), "warnings", swap.warnings());
    }

    private Preview axisPreview(UUID actor, Parameters args, boolean lock) {
        AxisChange change = schedules.findAxes(actor, args.id(TOURNAMENT), args.number(BOARD),
                args.id(FIRST_PAIR), args.id(SECOND_PAIR));
        if (change.planned() == null && change.recorded() == null) {
            throw new ToolError("MEETING_UNAVAILABLE", "Для этих пар на сдаче нет назначения или утверждённого результата.");
        }
        String summary = "Поменять оси на сдаче " + change.board() + ". "
                + (change.planned() == null ? "" : "Будет изменено назначение в туре " + change.planned().placement().round()
                + " за столом " + (change.planned().placement().table() + 1) + ". ")
                + (change.recorded() == null ? "" : "Будет изменён утверждённый результат.");
        return new Preview(true, summary.strip(), List.of(change), change);
    }

    private static Map<String, Boolean> axisResult(AxisChange change) {
        return Map.of("schedule_changed", change.planned() != null, "result_changed", change.recorded() != null);
    }

    private static Action action(String name, String description, Planner planner, Writer writer, Field... fields) {
        return new Action(name, description, Role.DIRECTOR, args -> args.id(TOURNAMENT), planner, writer, List.of(fields));
    }

    public record Assignment(int board_number, int round_number, int table_number, UUID ns_pair_id, UUID ew_pair_id,
                             boolean team, UUID meeting_id, String entry_status, boolean withdrawn) {
        private static Assignment from(ScheduledBoard board) {
            Placement slot = board.placement();
            return new Assignment(slot.board(), slot.round(), slot.table() + 1, slot.ns(), slot.ew(), slot.team(),
                    board.meetingId(), board.status() == null ? null : board.status().name(), board.withdrawn());
        }

        private static Assignment from(Placement slot) {
            return new Assignment(slot.board(), slot.round(), slot.table() + 1, slot.ns(), slot.ew(), slot.team(), null, null, false);
        }
    }
}
