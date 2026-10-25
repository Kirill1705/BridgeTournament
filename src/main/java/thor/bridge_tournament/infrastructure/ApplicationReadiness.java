package thor.bridge_tournament.infrastructure;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

@Component
@Profile("vps")
public class ApplicationReadiness {
    private final Path marker = Path.of(System.getProperty("java.io.tmpdir"), "bridge-ready");

    @EventListener(ApplicationReadyEvent.class)
    public void ready() throws IOException {
        Files.writeString(marker, "ready");
    }

    @EventListener(ContextClosedEvent.class)
    public void stopping() throws IOException {
        Files.deleteIfExists(marker);
    }
}
