package thor.bridge_tournament.mcp;

import io.modelcontextprotocol.server.McpStatelessServerFeatures.SyncToolSpecification;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.domain.tournament.CountType;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.dto.movement.PairMovementEntryDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentPlayers;
import thor.bridge_tournament.core.port.dto.tournament_result.PersonalTournamentResultsDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TeamTournamentReportDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentProtocolDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentReportDto;
import thor.bridge_tournament.core.port.input.BoardEntryEditService;
import thor.bridge_tournament.core.port.input.MovementService;
import thor.bridge_tournament.core.port.input.TournamentEntryOptionsService;
import thor.bridge_tournament.core.port.input.TournamentEntryOptionsService.DirectorEntryContext;
import thor.bridge_tournament.core.port.input.TournamentResultService;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.input.TournamentTeamService;
import thor.bridge_tournament.core.port.input.UserService;
import thor.bridge_tournament.core.port.input.UserSettingsService;
import thor.bridge_tournament.core.service.access.TournamentOperationsAccess;
import thor.bridge_tournament.core.service.access.TournamentOperationsAccess.Role;
import thor.bridge_tournament.core.service.access.TournamentOperationsQueries;
import thor.bridge_tournament.core.service.access.TournamentOperationsQueries.ScheduledMeeting;
import thor.bridge_tournament.core.service.access.TournamentOperationsQueries.BoardReference;
import thor.bridge_tournament.mcp.McpToolCatalog.Field;
import thor.bridge_tournament.mcp.McpToolCatalog.Parameters;
import thor.bridge_tournament.mcp.McpToolCatalog.ToolError;
import thor.bridge_tournament.presentation.DomainErrorMessages;
import thor.bridge_tournament.presentation.html.HtmlProtocolCreator;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import static thor.bridge_tournament.mcp.McpToolCatalog.*;

@Component
@Profile(McpApplication.PROFILE)
public class McpQueryTools implements McpExtendedCatalog {
    public static final String TOURNAMENT = "tournament_id";
    public static final String BOARD = "board_number";
    public static final String PAIR = "pair_id";
    public static final Field TOURNAMENT_ID = uuid(TOURNAMENT, true);
    public static final Field BOARD_NUMBER = required(BOARD, "integer");
    public static final Field LIMIT = optional("limit", "integer");
    public static final Field CURSOR = optional("cursor", "string");
    public static final Field BOARD_REF = object("board_ref", true, optional("board_id", "integer"),
            uuid(TOURNAMENT, false), optional(BOARD, "integer"));
    private static final Field FORMAT = choice("format", false, "json", "html");
    private static final Field SCORING = choice("scoring", false, "default", "IMP", "MP");
    private static final Field TEAM = uuid("team_id", false);
    private static final Field OPPONENT_TEAM = uuid("opponent_team_id", false);
    private static final Field ROLE = choice("as_role", true, "player", "director");

    private final TournamentOperationsQueries queries;
    private final TournamentOperationsAccess access;
    private final TournamentService tournaments;
    private final UserService users;
    private final UserSettingsService settings;
    private final TournamentTeamService teams;
    private final TournamentResultService results;
    private final MovementService movement;
    private final TournamentEntryOptionsService entryOptions;
    private final BoardEntryEditService edits;
    private final HtmlProtocolCreator html;

    public McpQueryTools(TournamentOperationsQueries queries, TournamentOperationsAccess access,
                         TournamentService tournaments, UserService users, UserSettingsService settings,
                         TournamentTeamService teams, TournamentResultService results, MovementService movement,
                         TournamentEntryOptionsService entryOptions, BoardEntryEditService edits, HtmlProtocolCreator html) {
        this.queries = queries;
        this.access = access;
        this.tournaments = tournaments;
        this.users = users;
        this.settings = settings;
        this.teams = teams;
        this.results = results;
        this.movement = movement;
        this.entryOptions = entryOptions;
        this.edits = edits;
        this.html = html;
    }

    @Override
    public List<SyncToolSpecification> tools() {
        return List.of(
                read("get_my_context", "Мой профиль, текущие турниры, моя пара и команда.", (actor, args) -> queries.myContext(actor)),
                read("list_registration_tournaments", "Турниры, открытые для записи в течение последнего часа.",
                        (actor, args) -> page(queries.registrationTournaments().stream()
                                .filter(tournament -> tournament.status() != TournamentStatus.FINISHED).toList(), args),
                        LIMIT, CURSOR),
                tournamentRead("get_tournament_context", "Текущий этап, настройки, роль и доступность результатов.",
                        (actor, args) -> queries.context(actor, args.id(TOURNAMENT)), TOURNAMENT_ID),
                tournamentRead("search_players", "Поиск игроков по точной фамилии или Telegram username.",
                        this::search, required("query", "string"), choice("by", true, "surname", "telegram_username"),
                        uuid(TOURNAMENT, false), LIMIT, CURSOR),
                read("get_registration_options", "Варианты записи в открытый турнир.",
                        (actor, args) -> tournaments.getRegistrationPlayers(args.id(TOURNAMENT)), TOURNAMENT_ID),
                tournamentRead("list_tournament_participants", "Участники, пары, игроки без пары, судьи или команды.",
                        this::participants, TOURNAMENT_ID, choice("kind", false, "players", "pairs", "unpaired", "directors", "teams"), LIMIT, CURSOR),
                tournamentRead("get_team_registration_options", "Пары, доступные для записи команды в указанной роли.",
                        this::teamOptions, TOURNAMENT_ID, ROLE),
                tournamentRead("get_tournament_readiness", "Условия старта, публикации или завершения турнира.",
                        this::readiness, TOURNAMENT_ID, choice("transition", true, "start", "publish_preliminary", "finish")),
                read("get_movement_card", "Карточка движения своей пары или пары, выбранной судьёй.",
                        this::movementCard, TOURNAMENT_ID, uuid(PAIR, false)),
                read("get_next_round", "Следующая встреча и сдачи, ожидающие игры.",
                        (actor, args) -> access.readSelected(actor, args.id(TOURNAMENT), Role.PLAYER,
                                () -> movement.getMovementNextRound(actor)), TOURNAMENT_ID),
                tournamentRead("list_tournament_boards", "Состояние сдач в пределах роли пользователя.",
                        this::boardStatuses, TOURNAMENT_ID, array("board_numbers", "integer"),
                        choice("status", false, "unplayed", "pending", "recorded"), LIMIT, CURSOR),
                tournamentRead("get_entry_options", "Варианты внесения результата по выбранной сдаче.", this::entryOptions,
                        TOURNAMENT_ID, BOARD_NUMBER, ROLE, uuid("first_pair_id", false)),
                tournamentRead("list_pending_confirmations", "Результаты, которые ожидают подтверждения.",
                        this::pending, TOURNAMENT_ID, choice("scope", true, "mine_to_confirm", "mine_submitted", "tournament"),
                        optional(BOARD, "integer"), LIMIT, CURSOR),
                read("get_my_last_entry", "Последняя запись для исправления, её версия и авторство.",
                        (actor, args) -> edits.getLastEntry(actor)),
                tournamentRead("get_board_protocol", "Протокол сдачи с командным сравнением, когда оно доступно.",
                        this::protocol, BOARD_REF, FORMAT),
                tournamentRead("get_pair_results", "Парные итоги или разрешённый персональный отчёт.",
                        this::pairResults, TOURNAMENT_ID, SCORING, uuid(PAIR, false), FORMAT, LIMIT, CURSOR),
                tournamentRead("get_team_results", "Командные итоги или протокол встречи.",
                        this::teamResults, TOURNAMENT_ID, SCORING, TEAM, OPPONENT_TEAM, FORMAT, LIMIT, CURSOR),
                tournamentRead("diagnose_team_board", "Объяснение наличия или отсутствия командного счёта по сдаче.",
                        this::diagnose, TOURNAMENT_ID, BOARD_NUMBER, TEAM, OPPONENT_TEAM),
                tournamentRead("get_board_deal", "Состояние расклада, разрешённые карты и минимакс.",
                        this::deal, BOARD_REF, choice("direction", false, "N", "E", "S", "W"), optional("include_cards", "boolean")),
                read("get_my_settings", "Мои настройки уведомлений, результатов и выбора сдачи.",
                        (actor, args) -> Map.of("settings", settings.getSettings().stream()
                                .map(setting -> settings.getSetting(actor, setting.key().name())).toList())));
    }

    private SyncToolSpecification tournamentRead(String name, String description, Handler handler, Field... fields) {
        return read(name, description, (actor, args) -> {
            if ("player".equals(args.value("as_role"))) return handler.call(actor, args);
            UUID id = args.value("board_ref") == null ? args.optionalId(TOURNAMENT) : boardRef(args).tournamentId();
            return access.withDirectorTarget(actor, id, () -> handler.call(actor, args));
        }, fields);
    }

    private Object search(UUID actor, Parameters args) {
        UUID tournament = args.optionalId(TOURNAMENT);
        if (tournament != null) access.require(actor, tournament, Role.DIRECTOR);
        String query = args.text("query");
        boolean surname = "surname".equals(args.text("by"));
        return page(tournament == null
                        ? (surname ? users.findBySurname(query) : users.findByUsername(IdentityProvider.TELEGRAM, query))
                        : (surname ? users.findBySurname(query, tournament) : users.findByUsername(IdentityProvider.TELEGRAM, query, tournament)),
                args);
    }

    private Object participants(UUID actor, Parameters args) {
        UUID id = args.id(TOURNAMENT);
        return switch (args.text("kind", "pairs")) {
            case "teams" -> page(queries.teams(actor, id), args);
            case "directors" -> page(queries.directors(actor, id), args);
            case "players" -> {
                TournamentPlayers roster = queries.roster(actor, id);
                yield page(java.util.stream.Stream.concat(roster.playersWithOutPair().stream(), roster.pairs().stream()
                        .flatMap(pair -> java.util.stream.Stream.of(pair.firstPlayer(), pair.secondPlayer()))).toList(), args);
            }
            case "unpaired" -> page(queries.roster(actor, id).playersWithOutPair(), args);
            default -> page(queries.pairs(actor, id), args);
        };
    }

    private Object teamOptions(UUID actor, Parameters args) {
        UUID id = args.id(TOURNAMENT);
        Role role = role(args);
        TournamentTeamService.RegistrationOptions options = access.readSelected(actor, id, role,
                () -> teams.registrationOptions(actor,
                        role == Role.DIRECTOR ? TournamentTeamService.Role.DIRECTOR : TournamentTeamService.Role.PLAYER));
        if (role == Role.PLAYER) return options;
        return Map.of("tournamentId", id, "pairs", options.pairs(), "teams", queries.teams(actor, id),
                "teamMovement", options.teamMovement());
    }

    private Object readiness(UUID actor, Parameters args) {
        TournamentOperationsQueries.Readiness plan = queries.readiness(actor, args.id(TOURNAMENT),
                args.text("transition"));
        return new Readiness(plan.blockers().isEmpty(), plan.blockers().stream().map(DomainErrorMessages::describe).toList(),
                plan.warnings(), plan.roster());
    }

    private Object movementCard(UUID actor, Parameters args) {
        UUID id = args.id(TOURNAMENT);
        UUID pairId = args.optionalId(PAIR);
        if (pairId == null) {
            return access.readSelected(actor, id, Role.PLAYER, () -> Map.of("rounds", movement.getMovementCard(actor)));
        }
        return access.asDirector(actor, id, false, () ->
                Map.of("rounds", movement.getMovementCardByTd(actor, queries.pair(id, pairId).firstPlayer().id())));
    }

    private Object boardStatuses(UUID actor, Parameters args) {
        Object numbers = args.value("board_numbers");
        String status = args.text("status", "all");
        return page(queries.boardStatuses(actor, args.id(TOURNAMENT)).stream()
                .filter(row -> !(numbers instanceof List<?> selected) || selected.contains(row.number()))
                .filter(row -> switch (status) {
                    case "unplayed" -> row.approved() == 0 && row.pending() == 0;
                    case "pending" -> row.pending() > 0;
                    case "recorded" -> row.approved() > 0;
                    default -> true;
                }).toList(), args);
    }

    private Object entryOptions(UUID actor, Parameters args) {
        UUID id = args.id(TOURNAMENT);
        int board = args.number(BOARD);
        Role role = role(args);
        return access.readSelected(actor, id, role, () -> entryOptions(actor, args, id, board, role));
    }

    private Object entryOptions(UUID actor, Parameters args, UUID id, int board, Role role) {
        if (role == Role.DIRECTOR) {
            UUID pair = args.optionalId("first_pair_id");
            DirectorEntryContext context = entryOptions.getDirectorEntryContext(actor);
            List<ScheduledMeeting> meetings = queries.meetingsForDirector(actor, id, board, pair);
            List<PairDto> available = pair == null
                    ? entryOptions.getAvailablePairsByTd(actor, board, null)
                    : entryOptions.getAvailablePairsByTd(actor, board,
                            entryOptions.getAvailablePairsByTd(actor, board, null).stream()
                                    .filter(option -> option.id().equals(pair)).findFirst()
                                    .orElseThrow(() -> new ToolError("PAIR_UNAVAILABLE", "Пара недоступна на этой сдаче."))
                                    .firstPlayer().id());
            return Map.of("context", context, "meetings", meetings, "pairs", available);
        }
        List<PairMovementEntryDto> schedule = movement.getMovementCard(actor).stream()
                .filter(row -> row.boards().contains(board)).toList();
        return Map.of("schedule", schedule, "opponents", entryOptions.getAvailableOpponents(actor, board),
                "sides", List.of("NS", "EW"));
    }

    private Object pending(UUID actor, Parameters args) {
        int board = args.number(BOARD, 0);
        return page(queries.confirmations(actor, args.id(TOURNAMENT), args.text("scope")).stream()
                .filter(entry -> board == 0 || entry.boardNumber() == board).toList(), args);
    }

    private Object protocol(UUID actor, Parameters args) {
        TournamentProtocolDto protocol = queries.protocol(actor, boardRef(args));
        return isHtml(args) ? html(html.create(protocol))
                : new Protocol(protocol.board(), protocol.countType(), protocol.protocol().entrySet().stream()
                        .map(row -> new ProtocolRow(row.getKey(), row.getValue())).toList(), protocol.teamProtocol());
    }

    private Object pairResults(UUID actor, Parameters args) {
        UUID id = args.id(TOURNAMENT);
        TournamentReportDto report = results.getReport(actor, id, scoring(args));
        UUID pair = args.optionalId(PAIR);
        if (pair != null) {
            if (!access.directs(actor, id) && queries.playerPair(actor, id).map(PairDto::id).filter(pair::equals).isEmpty()) {
                throw new ToolError("PAIR_UNAVAILABLE", "Персональные результаты другой пары доступны судье.");
            }
            PersonalTournamentResultsDto personal = report.personalResults().stream().filter(row -> row.pair().id().equals(pair)).findFirst()
                    .orElseThrow(() -> new ToolError("PAIR_UNAVAILABLE", "У пары пока нет результатов."));
            if (isHtml(args)) return html(html.create(new TournamentReportDto(report.results(), List.of(), List.of(personal))));
            return Map.of("pair", personal.pair(), "boards", page(personal.boards(), args), "result", personal.result());
        }
        return isHtml(args) ? html(html.create(report)) : page(report.results().ranks(), args);
    }

    private Object teamResults(UUID actor, Parameters args) {
        TeamTournamentReportDto report = teams.getReportIfTeamsEnabled(actor, args.id(TOURNAMENT), scoring(args));
        UUID team = args.optionalId("team_id");
        UUID opponent = args.optionalId("opponent_team_id");
        List<TeamTournamentReportDto.Match> matches = filteredMatches(report, team, opponent);
        if (isHtml(args)) return html(html.create(new TeamTournamentReportDto(report.tournament(), report.teams(),
                report.standings(), matches, report.protocols())));
        return team == null && opponent == null ? page(report.standings(), args) : page(matches, args);
    }

    private Object diagnose(UUID actor, Parameters args) {
        UUID tournamentId = args.id(TOURNAMENT);
        int number = args.number(BOARD);
        TeamTournamentReportDto report = teams.getReportIfTeamsEnabled(actor, tournamentId, Optional.empty());
        List<TeamTournamentReportDto.Board> detail = filteredMatches(report, args.optionalId("team_id"), args.optionalId("opponent_team_id"))
                .stream().flatMap(match -> match.boards().stream()).filter(board -> board.board().number() == number).toList();
        long scored = detail.stream().filter(TeamTournamentReportDto.Board::scored).count();
        long partial = detail.stream().filter(board -> !board.scored() && (board.openRoom() != null || board.closedRoom() != null)).count();
        long pending = access.directs(actor, tournamentId)
                ? queries.confirmations(actor, tournamentId, "tournament").stream().filter(entry -> entry.boardNumber() == number).count() : 0;
        boolean different = scored == 0 && queries.teamPairsPlayedDifferentOpponents(actor, tournamentId, number,
                args.optionalId("team_id"), args.optionalId("opponent_team_id"));
        String state = scored > 0 ? "SCORED" : different ? "DIFFERENT_OPPONENTS" : pending > 0 ? "AWAITING_CONFIRMATION"
                : partial > 0 ? "SECOND_TABLE_PENDING" : "NO_MATCHING_RESULTS";
        return Map.of("status", state, "scored", scored, "incomplete", partial, "pending_confirmations", pending);
    }

    private Object deal(UUID actor, Parameters args) {
        BoardDto board = queries.protocol(actor, boardRef(args)).board();
        String direction = args.text("direction", "");
        Map<String, String> hands = board.deal() == null ? Map.of() : board.deal().hands();
        if (!direction.isEmpty()) hands = hands.containsKey(direction) ? Map.of(direction, hands.get(direction)) : Map.of();
        return new DealView(board.id(), board.number(), List.copyOf(hands.keySet()), args.bool("include_cards", false) ? hands : Map.of(),
                board.doubleDummy() != null, args.bool("include_cards", false) ? board.doubleDummy() : null);
    }

    private static Role role(Parameters args) {
        return "director".equals(args.text("as_role")) ? Role.DIRECTOR : Role.PLAYER;
    }

    public static BoardReference boardRef(Parameters args) {
        Parameters ref = args.object("board_ref");
        UUID tournament = ref.optionalId(TOURNAMENT);
        Integer number = ref.value(BOARD) == null ? null : ref.number(BOARD);
        Integer id = ref.value("board_id") == null ? null : ref.number("board_id");
        if (id == null && (tournament == null || number == null || number <= 0) || id != null && (id <= 0 || number != null)) {
            throw new ToolError("INVALID_ARGUMENT", "Укажите board_id либо tournament_id и положительный board_number.");
        }
        return new BoardReference(tournament, number, id);
    }

    public static <T> Page<T> page(List<T> values, Parameters args) {
        int count = args.number("limit", 30);
        int next = Integer.parseInt(args.text("cursor", "0"));
        if (count < 1 || count > 100 || next < 0 || next > values.size()) {
            throw new ToolError("INVALID_PAGE", "Проверьте cursor и limit от 1 до 100.");
        }
        int end = Math.min(next + count, values.size());
        return new Page<>(values.subList(next, end), end == values.size() ? null : Integer.toString(end));
    }

    private static boolean isHtml(Parameters args) {
        return "html".equals(args.text("format", "json"));
    }

    private static Optional<CountType> scoring(Parameters args) {
        String name = args.text("scoring", "default");
        return "default".equals(name) ? Optional.empty() : Optional.of(CountType.fromStandardName(name));
    }

    private static List<TeamTournamentReportDto.Match> filteredMatches(TeamTournamentReportDto report, UUID team, UUID opponent) {
        return report.matches().stream().filter(match -> containsTeam(match, team) && containsTeam(match, opponent)).toList();
    }

    private static boolean containsTeam(TeamTournamentReportDto.Match match, UUID id) {
        return id == null || Objects.equals(match.home().id(), id) || Objects.equals(match.away().id(), id);
    }

    private static Map<String, String> html(File file) {
        try {
            return Map.of("html", Files.readString(file.toPath()));
        } catch (IOException error) {
            throw new IllegalStateException("Cannot read HTML report", error);
        } finally {
            file.delete();
        }
    }

    public record Page<T>(List<T> items, String next_cursor) {}
    public record Protocol(BoardDto board, String scoring, List<ProtocolRow> rows, Object teamComparison) {}
    public record ProtocolRow(BoardEntryDto result, double score) {}
    public record Readiness(boolean ready, List<String> blockers, List<String> warnings, Object roster) {}
    public record DealView(int boardId, int number, List<String> filled, Map<String, String> hands,
                           boolean minimaxAvailable, Object minimax) {}
}
