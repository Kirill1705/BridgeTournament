package thor.bridge_tournament.mcp.write;

import thor.bridge_tournament.core.service.access.TournamentOperationsAccess.Role;
import thor.bridge_tournament.core.service.access.TournamentOperationsPlans.Preview;
import thor.bridge_tournament.mcp.McpToolCatalog.Field;
import thor.bridge_tournament.mcp.McpToolCatalog.Parameters;

import java.util.List;
import java.util.UUID;

public interface McpMutationSource {
    List<Action> actions();

    record Action(String name, String description, Role role, Target target, Planner planner, Writer writer,
                  List<Field> fields) {}

    @FunctionalInterface
    interface Target {
        UUID tournament(Parameters args);
    }

    @FunctionalInterface
    interface Planner {
        Preview plan(UUID actor, Parameters args, boolean lock);
    }

    @FunctionalInterface
    interface Writer {
        Object apply(UUID actor, Parameters args, Object detail);
    }
}
