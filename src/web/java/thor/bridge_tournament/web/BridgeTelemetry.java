package thor.bridge_tournament.web;

import io.micrometer.core.instrument.MeterRegistry;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import thor.bridge_tournament.infrastructure.dds.AsyncBoardAnalysisCalculator;
import thor.bridge_tournament.presentation.telegram.HandPhotos;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

@Aspect
@Component
@Profile("observability")
public class BridgeTelemetry {
    private static final Logger EVENTS = LoggerFactory.getLogger("bridge.telemetry");
    private static final String OPERATION = "operation";
    private static final String OUTCOME = "outcome";
    private static final String SUCCESS = "success";
    private static final String ERROR = "error";
    private static final String AUTH = "bridge.auth.attempts";
    private static final String DDS = "dds";
    private static final String RECOGNITION = "recognition";
    private static final String TELEGRAM = "telegram";
    private final MeterRegistry metrics;
    private final JdbcTemplate jdbc;
    private final AtomicInteger database;
    private final AtomicInteger recognition;
    private final AtomicBoolean checking = new AtomicBoolean();
    private final HttpClient client;
    private final HttpRequest health;

    public BridgeTelemetry(MeterRegistry metrics, JdbcTemplate jdbc, DirectorUpdates updates,
                           ObjectProvider<AsyncBoardAnalysisCalculator> calculator,
                           @Value("${bridge.hand-recognition.url:}") String url) {
        this.metrics = metrics;
        this.jdbc = jdbc;
        metrics.gauge("bridge.websocket.connections", updates, DirectorUpdates::connections);
        calculator.ifAvailable(dds -> {
            metrics.gauge("bridge.dds.queue", dds, AsyncBoardAnalysisCalculator::queued);
            dds.onCompletion((outcome, nanos) -> record(DDS, outcome, nanos));
        });
        database = metrics.gauge("bridge.database.up", new AtomicInteger(-1));
        recognition = url.isBlank() ? null : metrics.gauge("bridge.recognition.up", new AtomicInteger(-1));
        client = url.isBlank() ? null : HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        health = url.isBlank() ? null : HttpRequest.newBuilder(URI.create(url).resolve("/health"))
                .timeout(Duration.ofSeconds(4)).GET().build();
        EVENTS.info("event=monitoring_started");
    }

    @Scheduled(fixedDelay = 15000)
    public void probe() {
        if (!checking.compareAndSet(false, true)) return;
        Thread.startVirtualThread(() -> {
            try {
                try {
                    jdbc.queryForObject("SELECT 1", Integer.class);
                    status(database, "postgres", true);
                } catch (RuntimeException error) {
                    status(database, "postgres", false);
                }
                if (health != null) {
                    try {
                        status(recognition, RECOGNITION, client.send(health, HttpResponse.BodyHandlers.discarding()).statusCode() == 200);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                    } catch (java.io.IOException error) {
                        status(recognition, RECOGNITION, false);
                    }
                }
            } finally {
                checking.set(false);
            }
        });
    }

    private static void status(AtomicInteger gauge, String service, boolean up) {
        int value = up ? 1 : 0;
        if (gauge.getAndSet(value) != value) EVENTS.info("event=dependency service={} up={}", service, up);
    }

    @Around("execution(* thor.bridge_tournament.web.WebAccounts.login(..)) || " +
            "execution(* thor.bridge_tournament.web.WebAccounts.register(..)) || " +
            "execution(* thor.bridge_tournament.web.WebAccounts.telegram(..)) || " +
            "execution(* thor.bridge_tournament.web.WebAccounts.finishLink(..))")
    public Object authentication(ProceedingJoinPoint call) throws Throwable {
        String operation = call.getSignature().getName();
        String outcome = ERROR;
        try {
            Object result = call.proceed();
            outcome = TELEGRAM.equals(operation) && result == null ? "pending" : SUCCESS;
            return result;
        } catch (ResponseStatusException rejected) {
            outcome = "rejected";
            throw rejected;
        } finally {
            metrics.counter(AUTH, OPERATION, operation, OUTCOME, outcome).increment();
            EVENTS.info("event=auth operation={} outcome={}", operation, outcome);
        }
    }

    @Around("execution(* thor.bridge_tournament.presentation.telegram.HandPhotos.recognize*(..)) || " +
            "execution(* thor.bridge_tournament.presentation.telegram.TelegramBotMainClass.consume(..))")
    public Object timed(ProceedingJoinPoint call) throws Throwable {
        long start = System.nanoTime();
        String operation = "consume".equals(call.getSignature().getName()) ? TELEGRAM : RECOGNITION;
        String outcome = ERROR;
        try {
            Object result = call.proceed();
            outcome = result instanceof HandPhotos.RejectedRecognition ? "rejected" : SUCCESS;
            return result;
        } finally {
            record(operation, outcome, System.nanoTime() - start);
        }
    }

    private void record(String operation, String outcome, long nanos) {
        metrics.timer("bridge.operation", OPERATION, operation, OUTCOME, outcome).record(nanos, TimeUnit.NANOSECONDS);
        EVENTS.info("event=operation operation={} outcome={} elapsed_ms={}", operation, outcome, TimeUnit.NANOSECONDS.toMillis(nanos));
    }
}
