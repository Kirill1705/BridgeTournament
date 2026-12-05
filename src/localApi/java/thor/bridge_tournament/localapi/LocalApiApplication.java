package thor.bridge_tournament.localapi;

import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.core.env.MapPropertySource;
import thor.bridge_tournament.BridgeTournamentApplication;

import java.util.Map;

public final class LocalApiApplication {
    public static final String PROFILE = "local-api";

    private LocalApiApplication() {}

    public static void main(String[] args) {
        new SpringApplicationBuilder(BridgeTournamentApplication.class)
                .profiles(PROFILE)
                .initializers(context -> context.getEnvironment().getPropertySources().addFirst(
                        new MapPropertySource("local API", Map.of(
                                "server.address", "127.0.0.1",
                                "telegrambots.enabled", "false"))))
                .properties(Map.of("server.port", "8081"))
                .run(args);
    }
}
