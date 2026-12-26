package thor.bridge_tournament.mcp.write;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import thor.bridge_tournament.core.domain.board.Direction;
import thor.bridge_tournament.core.domain.board.PairSide;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.board.PairBoardResult;
import thor.bridge_tournament.core.port.dto.board.RawBoardEntry;
import thor.bridge_tournament.core.port.input.BoardDealService;
import thor.bridge_tournament.core.port.input.BoardEntryConfirmationService;
import thor.bridge_tournament.core.port.input.BoardEntryEditService;
import thor.bridge_tournament.core.port.input.BoardEntryService;
import thor.bridge_tournament.core.port.input.BoardService;
import thor.bridge_tournament.core.port.input.MovementService;
import thor.bridge_tournament.core.port.input.TournamentBoardEntryService;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.output.repository.BoardEntryRepository;
import thor.bridge_tournament.core.port.output.repository.BoardRepository;
import thor.bridge_tournament.core.service.access.TournamentOperationsAccess.Role;
import thor.bridge_tournament.core.service.access.TournamentOperationsPlans;
import thor.bridge_tournament.core.service.access.TournamentOperationsPlans.DirectorEntry;
import thor.bridge_tournament.core.service.access.TournamentOperationsPlans.HandChange;
import thor.bridge_tournament.core.service.access.TournamentOperationsPlans.Withdrawal;
import thor.bridge_tournament.core.service.access.TournamentOperationsQueries;
import thor.bridge_tournament.core.service.access.TournamentOperationsQueries.BoardReference;
import thor.bridge_tournament.mcp.McpApplication;
import thor.bridge_tournament.mcp.McpToolCatalog.Field;
import thor.bridge_tournament.mcp.McpToolCatalog.Parameters;
import thor.bridge_tournament.mcp.McpToolCatalog.ToolError;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static thor.bridge_tournament.mcp.McpQueryTools.*;
import static thor.bridge_tournament.mcp.McpToolCatalog.*;

@Component
@Profile(McpApplication.PROFILE)
public record McpBoardChanges(TournamentBoardEntryService tournamentEntries, BoardEntryService standaloneEntries,
                              BoardEntryEditService edits, BoardEntryConfirmationService confirmations,
                              MovementService movement, BoardService boardService, BoardDealService deals,
                              TournamentService tournaments, BoardRepository boards, BoardEntryRepository entries,
                              TournamentOperationsPlans plans, TournamentOperationsQueries queries,
                              McpUploads uploads) implements McpMutationSource {
    private static final Field ENTRY = object("entry", true, required("contract", "string"),
            choice("declarer", false, "N", "E", "S", "W"), optional("lead", "string"), required("result", "integer"));
    private static final Field MEETING = object("meeting", true, uuid("meeting_id", false),
            uuid("ns_pair_id", false), uuid("ew_pair_id", false));
    private static final Field OPPONENT = uuid("opponent_pair_id", false);
    private static final Field PAIR_SIDE = choice("pair_side", false, "NS", "EW");
    private static final Field ENTRY_ID = uuid("entry_id", true);
    private static final Field SCORING_MODE = choice("scoring", false, "IMP", "MP");
    private static final Field BOARD_ID = required("board_id", "integer");
    private static final Field REVISION = required("expected_revision", "integer");
    private static final Field DIRECTION = choice("direction", true, "N", "E", "S", "W");

    @Override
    public List<Action> actions() {
        return List.of(
                new Action("submit_board_result",
                        "Внести результат по внутреннему ID отдельной сдачи или по номеру в текущем турнире.",
                        Role.PLAYER, args -> resultBoardRef(args).tournamentId(), null, this::submitByReference,
                        List.of(BOARD_REF, ENTRY, SCORING_MODE, OPPONENT, PAIR_SIDE, optional("imp_trim_percent", "number"))),
                action("submit_my_tournament_result", "Внести результат своей пары в турнир.", Role.PLAYER, null,
                        (actor, args, detail) -> submitPlayer(actor, args, args.id(TOURNAMENT), args.number(BOARD)),
                        TOURNAMENT_ID, BOARD_NUMBER, ENTRY, OPPONENT, PAIR_SIDE),
                action("save_director_result", "Внести или исправить результат судьёй.", Role.DIRECTOR,
                        this::directorPreview, this::submitDirector, TOURNAMENT_ID, BOARD_NUMBER, MEETING,
                        ENTRY, optional("expected_revision", "integer")),
                action("edit_my_last_entry", "Исправить свой последний ввод по указанной версии.", null, null,
                        (actor, args, detail) -> result(edits.updateLastEntry(actor, args.id("entry_id"),
                                args.number("expected_revision"), rawEntry(args))), ENTRY_ID, REVISION, ENTRY),
                action("respond_to_confirmation", "Подтвердить или отклонить результат соперника.", Role.PLAYER, null,
                        this::respond, TOURNAMENT_ID, ENTRY_ID, REVISION, choice("decision", true, "approve", "reject")),
                action("withdraw_board_from_movement", "Удалить результат и снять сдачу с этой встречи либо отложить несостоявшуюся игру. "
                                + "Для удаления передайте entry_id и expected_revision из актуального протокола.",
                        Role.DIRECTOR, this::withdrawalPreview,
                        (actor, args, detail) -> {
                            Withdrawal selected = (Withdrawal) detail;
                            return Map.of("removedExistingResult", movement.withdrawBoard(actor, selected.playerId(),
                                    args.number(BOARD), selected.saved()));
                        }, TOURNAMENT_ID, uuid(PAIR, true), BOARD_NUMBER, uuid("entry_id", false), optional("expected_revision", "integer")),
                action("submit_standalone_result", "Внести результат отдельной сдачи вне турниров.", null, null,
                        (actor, args, detail) -> submitStandalone(actor, args, args.number("board_id")),
                        BOARD_ID, choice("scoring", true, "IMP", "MP"), ENTRY,
                        optional("imp_trim_percent", "number")),
                action("create_standalone_board", "Создать отдельную сдачу со своим номером и необязательным раскладом.", null, null,
                        this::createBoard, BOARD_NUMBER, optional("pbn_text", "string")),
                action("attach_board_to_tournament", "Добавить существующую сдачу в турнир.", Role.DIRECTOR,
                        (actor, args, lock) -> plans.attach(actor, args.id(TOURNAMENT), args.number("board_id"), lock),
                        (actor, args, detail) -> {
                            tournaments.addBoardToTournament(args.number("board_id"), actor);
                            return null;
                        }, TOURNAMENT_ID, BOARD_ID),
                action("import_tournament_pbn", "Импортировать расклады PBN в турнир.", Role.DIRECTOR,
                        (actor, args, lock) -> plans.importPbn(actor, args.id(TOURNAMENT), pbnText(actor, args)),
                        (actor, args, detail) -> Map.of("imported", deals.addPbn(actor, pbnText(actor, args))),
                        TOURNAMENT_ID, optional("pbn_text", "string"), uuid("upload_id", false)),
                boardAction("save_board_hand", "Внести руку с проверкой конфликтов и перезаписи.", this::handPreview, this::saveHand,
                        BOARD_REF, DIRECTION, required("hand_pbn", "string"), choice("conflict_resolution", false, "CLEAR_CONFLICTS", "CLEAR_ALL")),
                boardAction("restore_missing_hand", "Восстановить четвёртую руку по трём имеющимся.", null,
                        (actor, args, detail) -> {
                            BoardReference ref = boardRef(args);
                            return ref.boardId() == null ? deals.restoreHand(actor, ref.tournamentId(), ref.boardNumber())
                                    : deals.restoreHand(actor, ref.boardId());
                        }, BOARD_REF),
                boardAction("clear_board_deal", "Очистить карты и минимакс.",
                        (actor, args, lock) -> plans.clearDeal(actor, boardRef(args), lock),
                        (actor, args, detail) -> {
                            BoardReference ref = boardRef(args);
                            if (ref.boardId() == null) deals.clearDealByNumber(actor, ref.tournamentId(), ref.boardNumber());
                            else deals.clearDealById(actor, ref.boardId());
                            return null;
                        }, BOARD_REF));
    }

    private static BoardReference resultBoardRef(Parameters args) {
        BoardReference ref = boardRef(args);
        if (ref.boardId() != null && ref.tournamentId() != null) {
            throw new ToolError("INVALID_ARGUMENT", "Для отдельной сдачи укажите только board_id, для турнира используйте board_number.");
        }
        return ref;
    }

    private Object submitByReference(UUID actor, Parameters args, Object detail) {
        BoardReference ref = resultBoardRef(args);
        if (ref.boardId() != null) {
            if (args.value("opponent_pair_id") != null || args.value("pair_side") != null) {
                throw new ToolError("INVALID_ARGUMENT", "Соперник и сторона пары доступны при вводе турнирного результата.");
            }
            return submitStandalone(actor, args, ref.boardId());
        }
        if (args.value("scoring") != null || args.value("imp_trim_percent") != null) {
            throw new ToolError("INVALID_ARGUMENT", "Для турнирного результата применяется подсчёт турнира.");
        }
        return submitPlayer(actor, args, ref.tournamentId(), ref.boardNumber());
    }

    private Object submitPlayer(UUID actor, Parameters args, UUID id, int board) {
        UUID opponent = args.optionalId("opponent_pair_id");
        String side = args.text("pair_side", null);
        UUID opponentPlayer = opponent == null ? null : queries.pair(id, opponent).firstPlayer().id();
        return result(tournamentEntries.addTournamentBoardEntryForPlayer(actor, board, rawEntry(args),
                opponentPlayer, side == null ? null : PairSide.valueOf(side)));
    }

    private TournamentOperationsPlans.Preview withdrawalPreview(UUID actor, Parameters args, boolean lock) {
        TournamentOperationsPlans.Preview preview = plans.withdraw(actor, args.id(TOURNAMENT), args.id(PAIR), args.number(BOARD));
        BoardEntryDto saved = ((Withdrawal) preview.detail()).saved();
        UUID entryId = args.optionalId("entry_id");
        if (entryId != null && (saved == null || !entryId.equals(saved.id()))
                || args.value("expected_revision") != null && (saved == null || args.number("expected_revision") != saved.revision())) {
            throw new ToolError("ENTRY_CHANGED", "Результат изменился. Перечитайте протокол перед удалением.");
        }
        return preview;
    }

    private TournamentOperationsPlans.Preview directorPreview(UUID actor, Parameters args, boolean lock) {
        Parameters meeting = args.object("meeting");
        Integer revision = args.value("expected_revision") == null ? null : args.number("expected_revision");
        RawBoardEntry entry = rawEntry(args);
        return plans.directorEntry(actor, args.id(TOURNAMENT), args.number(BOARD), meeting.optionalId("meeting_id"),
                meeting.optionalId("ns_pair_id"), meeting.optionalId("ew_pair_id"), revision,
                entry.contract() + " " + entry.result());
    }

    private Object submitDirector(UUID actor, Parameters args, Object detail) {
        DirectorEntry selected = (DirectorEntry) detail;
        return result(tournamentEntries.addTournamentBoardEntryByTd(actor, args.number(BOARD), rawEntry(args),
                selected.first(), selected.second(), selected.conflicts()));
    }

    private Object respond(UUID actor, Parameters args, Object detail) {
        UUID id = args.id("entry_id");
        if (entries.findTournamentId(id).filter(args.id(TOURNAMENT)::equals).isEmpty()) {
            throw new ToolError("ENTRY_UNAVAILABLE", "Результат недоступен в этом турнире.");
        }
        int revision = args.number("expected_revision");
        return Map.of("outcome", "approve".equals(args.text("decision")) ? confirmations.confirm(actor, id, revision)
                : confirmations.reject(actor, id, revision));
    }

    private Object submitStandalone(UUID actor, Parameters args, int board) {
        if (!boards.getTournamentIds(board).isEmpty()) {
            throw new ToolError("TOURNAMENT_BOARD", "Эта сдача относится к турниру. Используйте турнирный ввод.");
        }
        if ("MP".equals(args.text("scoring"))) return result(standaloneEntries.addBoardEntryMp(actor, board, rawEntry(args)));
        Double fraction = args.value("imp_trim_percent") instanceof Number number ? number.doubleValue() / 100 : null;
        return result(standaloneEntries.addBoardEntryImps(actor, board, rawEntry(args), fraction));
    }

    private Object createBoard(UUID actor, Parameters args, Object detail) {
        int number = args.number(BOARD);
        int id = args.value("pbn_text") == null ? boardService.addBoard(number) : boardService.addBoard(number, args.text("pbn_text"));
        return Map.of("board_id", id);
    }

    private String pbnText(UUID actor, Parameters args) {
        UUID upload = args.optionalId("upload_id");
        String text = args.text("pbn_text", null);
        if (upload != null && text != null) throw new ToolError("INVALID_ARGUMENT", "Укажите только pbn_text или upload_id.");
        if (upload == null) return args.text("pbn_text");
        McpUploads.Upload file = uploads.get(actor, upload);
        if (!McpUploads.PBN.equals(file.type())) throw new ToolError("INVALID_FILE", "Выберите загруженный PBN.");
        return new String(file.bytes(), StandardCharsets.UTF_8);
    }

    private Object saveHand(UUID actor, Parameters args, Object detail) {
        BoardReference ref = boardRef(args);
        Direction direction = direction(args);
        String hand = args.text("hand_pbn");
        HandChange plan = (HandChange) detail;
        if (!plan.conflicts().isEmpty()) {
            if (ref.boardId() == null) deals.resolveHandConflict(actor, ref.tournamentId(), ref.boardNumber(),
                    direction, hand, plan.previous(), plan.confirmation());
            else deals.resolveHandConflict(actor, ref.boardId(), direction, hand, plan.previous(), plan.confirmation());
            return null;
        }
        boolean restored = ref.boardId() == null ? deals.setHand(actor, ref.tournamentId(), ref.boardNumber(), direction, hand, plan.previous())
                : deals.setHand(actor, ref.boardId(), direction, hand, plan.previous());
        return Map.of("restored_missing_hand", restored);
    }

    private TournamentOperationsPlans.Preview handPreview(UUID actor, Parameters args, boolean lock) {
        TournamentOperationsPlans.Preview preview = plans.hand(actor, boardRef(args), direction(args), args.text("hand_pbn"),
                args.text("conflict_resolution", null), lock);
        HandChange change = (HandChange) preview.detail();
        if (!change.conflicts().isEmpty() && change.confirmation() == null) {
            throw new ToolError("RESOLUTION_REQUIRED", "Конфликтуют руки " + change.conflicts()
                    + ". Укажите CLEAR_CONFLICTS или CLEAR_ALL в conflict_resolution и повторите предпросмотр.");
        }
        return preview;
    }

    private static Action action(String name, String description, Role role, Planner planner, Writer writer, Field... fields) {
        return new Action(name, description, role, args -> args.optionalId(TOURNAMENT), planner, writer, List.of(fields));
    }

    public static Action boardAction(String name, String description, Planner planner, Writer writer, Field... fields) {
        return new Action(name, description, Role.PARTICIPANT, args -> boardRef(args).tournamentId(), planner, writer, List.of(fields));
    }

    private static Direction direction(Parameters args) {
        return Direction.valueOf(args.text("direction"));
    }

    private static RawBoardEntry rawEntry(Parameters args) {
        Parameters entry = args.object("entry");
        return new RawBoardEntry(entry.text("contract"), entry.text("declarer", null), entry.text("lead", null), entry.number("result"));
    }

    private static Object result(PairBoardResult result) {
        return new EntryOutcome(result.entryId(), result.revision(), result.status(), result.points(),
                result.duplicatePoints(), result.countType(), result.warning());
    }

    public record EntryOutcome(UUID entry_id, int revision, Object status, int points, double duplicatePoints,
                               String scoring, String warning) {}
}
