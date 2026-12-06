package thor.bridge_tournament.mcp;

import org.springframework.boot.builder.SpringApplicationBuilder;
import thor.bridge_tournament.BridgeTournamentApplication;

public final class McpApplication {
    public static final String PROFILE = "mcp";

    private McpApplication() {}

    public static void main(String[] args) {
        new SpringApplicationBuilder(BridgeTournamentApplication.class).profiles(PROFILE).run(args);
    }
}
