package thor.bridge_tournament.mcp;

import io.modelcontextprotocol.server.McpStatelessServerFeatures.SyncToolSpecification;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import thor.bridge_tournament.core.port.output.repository.TournamentActivityRepository;
import thor.bridge_tournament.core.port.output.repository.TournamentActivityRepository.Event;
import thor.bridge_tournament.core.service.access.TournamentOperationsAccess;
import thor.bridge_tournament.core.service.access.TournamentOperationsAccess.Role;
import thor.bridge_tournament.mcp.McpToolCatalog.Parameters;
import thor.bridge_tournament.mcp.McpToolCatalog.ToolError;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.UUID;

import static thor.bridge_tournament.mcp.McpQueryTools.*;
import static thor.bridge_tournament.mcp.McpToolCatalog.*;

@Component
@Profile(McpApplication.PROFILE)
public record McpActivityTools(TournamentOperationsAccess access, TournamentActivityRepository events) implements McpExtendedCatalog {
    @Override
    public List<SyncToolSpecification> tools() {
        return List.of(read("list_tournament_events", "Журнал турнира: этапы, состав, записи, подтверждения и доставка.",
                this::activity, TOURNAMENT_ID, optional(BOARD, "integer"), uuid("entry_id", false),
                optional("kind", "string"), optional("since", "string"), LIMIT, CURSOR));
    }

    private Object activity(UUID actor, Parameters args) {
        UUID tournament = args.id(TOURNAMENT);
        access.require(actor, tournament, Role.DIRECTOR);
        int limit = args.number("limit", 30);
        long before = Long.parseLong(args.text("cursor", Long.toString(Long.MAX_VALUE)));
        if (limit < 1 || limit > 100 || before < 1) throw new ToolError("INVALID_PAGE", "Проверьте cursor и limit от 1 до 100.");
        String sinceText = args.text("since", null);
        Instant since;
        try {
            since = sinceText == null ? null : Instant.parse(sinceText);
        } catch (DateTimeParseException ignored) {
            throw new ToolError("INVALID_DATE", "Укажите since в ISO-формате с часовым поясом.");
        }
        List<Event> rows = events.list(tournament, args.value(BOARD) == null ? null : args.number(BOARD),
                args.optionalId("entry_id"), args.text("kind", null), since, before, limit + 1);
        return rows.size() <= limit ? new McpQueryTools.Page<>(rows, null)
                : new McpQueryTools.Page<>(rows.subList(0, limit), Long.toString(rows.get(limit - 1).id()));
    }
}
