package thor.bridge_tournament.web;

import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.core.env.MapPropertySource;
import thor.bridge_tournament.BridgeTournamentApplication;

import java.util.Map;

public final class WebApplication {
    private WebApplication() {}

    public static void main(String[] args) {
        new SpringApplicationBuilder(BridgeTournamentApplication.class)
                .profiles("web")
                .initializers(context -> context.getEnvironment().getPropertySources().addFirst(
                        new MapPropertySource("local website", Map.of("server.address", "127.0.0.1"))))
                .run(args);
    }
}
