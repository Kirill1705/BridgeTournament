package thor.bridge_tournament.web;

import org.springframework.boot.builder.SpringApplicationBuilder;
import thor.bridge_tournament.BridgeTournamentApplication;

public final class WebApplication {
    private WebApplication() {}

    public static void main(String[] args) {
        new SpringApplicationBuilder(BridgeTournamentApplication.class)
                .profiles("web")
                .run(args);
    }
}
