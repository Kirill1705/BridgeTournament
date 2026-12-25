package thor.bridge_tournament.web;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.ConsumptionProbe;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.validation.constraints.Min;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.util.Locale;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;

@Component
@EnableConfigurationProperties(WebRateLimits.Settings.class)
public class WebRateLimits {
    private static final Logger LOG = LoggerFactory.getLogger(WebRateLimits.class);
    private static final Logger EVENTS = LoggerFactory.getLogger("bridge.telemetry");
    private static final int CAPACITY = 8192;
    private static final Duration MINUTE = Duration.ofMinutes(1);
    private final Cache<Key, Bucket> buckets = Caffeine.newBuilder().maximumSize(CAPACITY)
            .expireAfterAccess(MINUTE).build();
    private final Cache<Name, Failure> failures;
    private final Settings settings;
    private final MeterRegistry metrics;
    private final Semaphore passwords;

    public WebRateLimits(Settings settings, MeterRegistry metrics) {
        this.settings = settings;
        this.metrics = metrics;
        this.passwords = new Semaphore(settings.passwordParallelism());
        failures = Caffeine.newBuilder().maximumSize(CAPACITY).expireAfterWrite(settings.failureWindow()).build();
        metrics.gauge("bridge.password.busy", passwords, permits -> settings.passwordParallelism() - permits.availablePermits());
        for (Action action : Action.values()) blocked(action);
    }

    public void check(Action action, String key) {
        int capacity = switch (action) {
            case LOGIN -> settings.login();
            case REGISTRATION -> settings.registration();
            case LOOKUP -> settings.lookup();
            case TELEGRAM -> settings.telegram();
            case RECOGNITION -> settings.recognition();
            case MINIMAX -> settings.minimax();
            default -> throw new IllegalArgumentException("Expected a per-minute limit");
        };
        Bucket bucket = buckets.get(new Key(action, key), ignored -> Bucket.builder()
                .addLimit(limit -> limit.capacity(capacity).refillGreedy(capacity, MINUTE)).build());
        ConsumptionProbe probe = bucket.tryConsumeAndReturnRemaining(1);
        if (!probe.isConsumed()) throw reject(action, probe.getNanosToWaitForRefill());
    }

    public String login(String surname, String name, Supplier<String> work) {
        Name key = new Name(surname.strip().toLowerCase(Locale.ROOT), name.strip().toLowerCase(Locale.ROOT));
        Failure previous = failures.getIfPresent(key);
        if (previous != null && previous.count() >= settings.failures()) {
            long remaining = settings.cooldown().toNanos() - (System.nanoTime() - previous.last());
            if (remaining > 0) throw reject(Action.ACCOUNT, remaining);
        }
        try {
            String result = password(work);
            failures.invalidate(key);
            return result;
        } catch (ResponseStatusException error) {
            if (error.getStatusCode() == HttpStatus.UNAUTHORIZED) {
                failures.asMap().compute(key, (ignored, current) -> {
                    long now = System.nanoTime();
                    boolean reset = current == null || now - current.first() >= settings.failureWindow().toNanos();
                    return reset ? new Failure(now, now, 1) : new Failure(current.first(), now, current.count() + 1);
                });
            }
            throw error;
        }
    }

    public <T> T password(Supplier<T> work) {
        if (!passwords.tryAcquire()) throw reject(Action.PASSWORD_BUSY, 1);
        try {
            return work.get();
        } finally {
            passwords.release();
        }
    }

    private Counter blocked(Action action) {
        return metrics.counter("bridge.rate.limited", "operation", action.name().toLowerCase(Locale.ROOT));
    }

    private ResponseStatusException reject(Action action, long delay) {
        long seconds = Math.max(1, Math.ceilDiv(delay, 1_000_000_000L));
        blocked(action).increment();
        LOG.info("web_rate_limited operation={} retry_after_seconds={}", action, seconds);
        EVENTS.info("event=rate_limited operation={} retry_after_seconds={}", action, seconds);
        return new Throttled(seconds);
    }

    public enum Action { LOGIN, REGISTRATION, LOOKUP, TELEGRAM, RECOGNITION, MINIMAX, ACCOUNT, PASSWORD_BUSY }

    @ConfigurationProperties("bridge.web.limits")
    @Validated
    public record Settings(@Min(1) int login, @Min(1) int registration, @Min(1) int lookup, @Min(1) int telegram,
                           @Min(1) int recognition, @Min(1) int minimax, @Min(1) int failures,
                           Duration failureWindow, Duration cooldown, @Min(1) int passwordParallelism) {
        public Settings {
            if (!failureWindow.isPositive() || !cooldown.isPositive() || cooldown.compareTo(failureWindow) > 0) {
                throw new IllegalArgumentException("Expected 0 < login cooldown <= login failure window");
            }
        }
    }

    private record Key(Action action, String identity) {}
    private record Name(String surname, String name) {}
    private record Failure(long first, long last, int count) {}

    private static final class Throttled extends ResponseStatusException {
        private final HttpHeaders headers = new HttpHeaders();

        private Throttled(long seconds) {
            super(HttpStatus.TOO_MANY_REQUESTS, "Слишком много запросов. Повторите через " + seconds + " с.");
            headers.set(HttpHeaders.RETRY_AFTER, Long.toString(seconds));
        }

        @Override
        public HttpHeaders getHeaders() {
            return headers;
        }
    }
}
