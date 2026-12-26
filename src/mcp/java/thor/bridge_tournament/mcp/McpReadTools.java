package thor.bridge_tournament.mcp;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.server.McpStatelessServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.exception.DomainException;
import thor.bridge_tournament.core.exception.TournamentAccessException;
import thor.bridge_tournament.core.exception.TournamentNotFoundException;
import thor.bridge_tournament.core.exception.TournamentSelectionChangedException;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.tournament.CurrentTournamentsDto;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentPlayers;
import thor.bridge_tournament.core.port.dto.tournament_result.PairTournamentResultDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentResultsDto;
import thor.bridge_tournament.core.port.input.TournamentResultService;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.service.access.TournamentOperationsAccess;
import thor.bridge_tournament.presentation.DomainErrorMessages;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiFunction;

@Component
@Profile(McpApplication.PROFILE)
public class McpReadTools {
    public static final String ACTOR = McpReadTools.class.getName() + ".actor";
    public static final String WRITABLE = McpReadTools.class.getName() + ".writable";

    private static final Logger LOG = LoggerFactory.getLogger(McpReadTools.class);
    private static final String TOURNAMENT_ID = "tournamentId";
    private static final Map<String, Object> NO_ARGUMENTS = Map.of("type", "object", "additionalProperties", false);
    private static final Map<String, Object> TOURNAMENT_ARGUMENT = Map.of("type", "object", "additionalProperties", false,
            "properties", Map.of(TOURNAMENT_ID, Map.of("type", "string", "format", "uuid")),
            "required", List.of(TOURNAMENT_ID));
    private static final McpSchema.ToolAnnotations READ_ONLY = McpSchema.ToolAnnotations.builder()
            .readOnlyHint(true).destructiveHint(false).idempotentHint(true).openWorldHint(false).build();

    private final TournamentService tournaments;
    private final TournamentOperationsAccess access;
    private final TournamentResultService results;
    private final ObjectMapper json = new ObjectMapper();

    public McpReadTools(TournamentService tournaments, TournamentResultService results, TournamentOperationsAccess access) {
        this.access = access;
        this.tournaments = tournaments;
        this.results = results;
    }

    public List<SyncToolSpecification> tools() {
        return List.of(
                tool("list_my_tournaments", "Текущие турниры пользователя как игрока и как судьи.", NO_ARGUMENTS,
                        (userId, arguments) -> current(userId)),
                tool("list_tournament_players", "Состав указанного турнира: пары и игроки без пары. Доступно судье.",
                        TOURNAMENT_ARGUMENT, (userId, arguments) -> players(userId, tournamentId(arguments))),
                tool("get_pair_tournament_results", "Места, очки и мастер-баллы пар в указанном турнире.",
                        TOURNAMENT_ARGUMENT, (userId, arguments) -> pairResults(userId, tournamentId(arguments))));
    }

    private SyncToolSpecification tool(String name, String description, Map<String, Object> input,
                                       BiFunction<UUID, Map<String, Object>, Object> handler) {
        McpSchema.Tool definition = McpSchema.Tool.builder().name(name).description(description)
                .inputSchema(input).annotations(READ_ONLY).build();
        return new SyncToolSpecification(definition, (context, request) -> call(name, handler, context, request));
    }

    private McpSchema.CallToolResult call(String name, BiFunction<UUID, Map<String, Object>, Object> handler,
                                         McpTransportContext context, McpSchema.CallToolRequest request) {
        if (!(context.get(ACTOR) instanceof UUID actor)) {
            return failure("AUTH_REQUIRED", "Подключите приложение к BridgeTournament заново.");
        }
        try {
            Map<String, Object> arguments = request.arguments() == null ? Map.of() : request.arguments();
            return response(handler.apply(actor, arguments), false);
        } catch (IllegalArgumentException ignored) {
            return failure("INVALID_ARGUMENT", "Укажите корректный tournamentId из списка ваших турниров.");
        } catch (TournamentSelectionChangedException | TournamentNotFoundException ignored) {
            return failure("TOURNAMENT_UNAVAILABLE", "Турнир недоступен. Обновите список своих текущих турниров.");
        } catch (TournamentAccessException error) {
            return switch (error.getReason()) {
                case DIRECTOR_REQUIRED -> failure("DIRECTOR_REQUIRED", DomainErrorMessages.describe(error));
                case RESULTS_NOT_PUBLISHED -> failure("RESULTS_NOT_PUBLISHED", DomainErrorMessages.describe(error));
                default -> failure("TOURNAMENT_UNAVAILABLE", "Турнир недоступен для этой операции.");
            };
        } catch (DomainException ignored) {
            return failure("TOURNAMENT_UNAVAILABLE", "Данные турнира пока недоступны.");
        } catch (RuntimeException error) {
            LOG.error("MCP read tool failed, call_id={} tool={} actor_id={}", MDC.get(McpToolLog.CALL_ID), name, actor, error);
            return failure("INTERNAL_ERROR", "Не удалось получить данные. Повторите запрос позже.");
        }
    }

    private Current current(UUID actor) {
        CurrentTournamentsDto current = tournaments.getCurrentTournaments(actor);
        return new Current(current.playerTournament() == null ? null : tournament(current.playerTournament().tournament()),
                current.directorTournament() == null ? null : tournament(current.directorTournament().tournament()));
    }

    private Players players(UUID actor, UUID tournamentId) {
        TournamentPlayers players = access.asDirector(actor, tournamentId, false,
                () -> tournaments.getAllPlayers(actor, tournamentId));
        return new Players(tournamentId, players.pairs().stream().map(McpReadTools::pair).toList(),
                players.playersWithOutPair().stream().map(McpReadTools::person).toList());
    }

    private Results pairResults(UUID actor, UUID tournamentId) {
        TournamentResultsDto result = access.withDirectorTarget(actor, tournamentId,
                () -> results.getResults(actor, tournamentId));
        return new Results(tournament(result.tournament()), result.ranks().stream().map(McpReadTools::standing).toList());
    }

    private static UUID tournamentId(Map<String, Object> arguments) {
        if (!(arguments.get(TOURNAMENT_ID) instanceof String id)) throw new IllegalArgumentException();
        UUID tournamentId = UUID.fromString(id);
        if (!tournamentId.toString().equalsIgnoreCase(id)) throw new IllegalArgumentException();
        return tournamentId;
    }

    private static Tournament tournament(TournamentDto dto) {
        return new Tournament(dto.id(), dto.name(), dto.status(), dto.countType(), dto.boards(), dto.rounds(), dto.hasSchedule(), dto.teamMovement());
    }

    private static Person person(UserDto user) {
        return new Person(user.name(), user.surname());
    }

    private static Pair pair(PairDto dto) {
        return new Pair(dto.id(), person(dto.firstPlayer()), person(dto.secondPlayer()));
    }

    private static Standing standing(PairTournamentResultDto dto) {
        return new Standing(dto.rank(), pair(dto.pair()), dto.points(), dto.countType(), dto.masterPoints());
    }

    private McpSchema.CallToolResult failure(String code, String message) {
        return response(Map.of("code", code, "message", message), true);
    }

    private McpSchema.CallToolResult response(Object value, boolean error) {
        try {
            return McpSchema.CallToolResult.builder().isError(error).structuredContent(value)
                    .addTextContent(json.writeValueAsString(value)).build();
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialize MCP response", e);
        }
    }

    public record Current(Tournament player, Tournament director) {}
    public record Players(UUID tournamentId, List<Pair> pairs, List<Person> withoutPair) {}
    public record Results(Tournament tournament, List<Standing> standings) {}
    public record Tournament(UUID id, String name, TournamentStatus status, String scoring, Integer boards,
                             Integer rounds, boolean hasSchedule, boolean teamMovement) {}
    public record Person(String name, String surname) {}
    public record Pair(UUID id, Person first, Person second) {}
    public record Standing(int rank, Pair pair, double points, String unit, int masterPoints) {}
}
