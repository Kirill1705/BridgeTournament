package thor.bridge_tournament.web;

import jakarta.annotation.PreDestroy;
import org.postgresql.PGConnection;
import org.postgresql.PGNotification;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** One PostgreSQL listener shared by all web sessions, including changes made by a separate bot. */
@Component
public class DirectorNotifications {
    private static final Logger LOG = LoggerFactory.getLogger(DirectorNotifications.class);
    private static final long HEARTBEAT_NANOS = TimeUnit.SECONDS.toNanos(25);
    private final DataSource source;
    private final DirectorUpdates updates;
    private volatile boolean stopping;
    private Thread listener;

    public DirectorNotifications(DataSource source, DirectorUpdates updates) {
        this.source = source;
        this.updates = updates;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        listener = Thread.ofVirtual().name("director-notifications").start(this::listen);
    }

    @PreDestroy
    public void stop() throws InterruptedException {
        stopping = true;
        if (listener != null) listener.join(3000);
    }

    private void listen() {
        while (!stopping) {
            try (Connection connection = source.getConnection();
                 Statement statement = connection.createStatement()) {
                PGConnection postgres = connection.unwrap(PGConnection.class);
                statement.execute("LISTEN bridge_director");
                LOG.info("web_live_listening backend_pid={}", postgres.getBackendPID());
                // Changes committed while the listener was disconnected have no replay log.
                updates.publish(Set.of(), true, false);
                long lastHeartbeat = System.nanoTime();
                while (!stopping) {
                    PGNotification[] events = postgres.getNotifications(1000);
                    boolean heartbeat = System.nanoTime() - lastHeartbeat >= HEARTBEAT_NANOS;
                    if (heartbeat) {
                        statement.execute("SELECT 1");
                        lastHeartbeat = System.nanoTime();
                    }
                    if (events.length == 0 && !heartbeat) continue;
                    Set<String> changes = new HashSet<>();
                    for (PGNotification event : events) changes.add(event.getParameter());
                    if (!changes.isEmpty()) LOG.info("web_live_notification scopes={} count={}", changes, events.length);
                    updates.publish(changes, false, heartbeat);
                }
                statement.execute("UNLISTEN bridge_director");
            } catch (SQLException | RuntimeException error) {
                if (stopping) return;
                LOG.warn("web_live_listener_failed retry_ms=2000", error);
                try {
                    Thread.sleep(2000);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }
}
