package thor.bridge_tournament.web;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import thor.bridge_tournament.web.WebRateLimits.Action;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class WebRateLimitsTests {
    private static final String KEY = "client";
    private static final String OK = "ok";
    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();
    private final WebRateLimits limits = new WebRateLimits(new WebRateLimits.Settings(
            1, 1, 1, 1, 1, 1, 2, Duration.ofMinutes(10), Duration.ofSeconds(30), 1), metrics);

    @Test
    public void budgetsAreIndependentAndHaveRetryAfter() {
        for (Action action : new Action[]{Action.LOOKUP, Action.REGISTRATION, Action.LOGIN, Action.TELEGRAM,
                Action.RECOGNITION, Action.MINIMAX}) {
            limits.check(action, KEY);
            ResponseStatusException error = assertThrows(ResponseStatusException.class, () -> limits.check(action, KEY));
            assertEquals(429, error.getStatusCode().value());
            assertTrue(Long.parseLong(error.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)) > 0);
            limits.check(action, "other");
        }
        assertEquals(1, metrics.get("bridge.rate.limited").tag("operation", "registration").counter().count());
    }

    @Test
    public void failuresFollowNormalizedNameAndSuccessfulLoginResetsThem() {
        failLogin();
        assertEquals(OK, limits.login(KEY, KEY, () -> OK));
        failLogin();
        failLogin();
        assertEquals(429, assertThrows(ResponseStatusException.class,
                () -> limits.login(" CLIENT ", KEY, () -> OK)).getStatusCode().value());
        assertEquals(OK, limits.login("other", KEY, () -> OK));
    }

    private void failLogin() {
        assertEquals(401, assertThrows(ResponseStatusException.class, () ->
                limits.login(KEY, KEY, () -> { throw new ResponseStatusException(HttpStatus.UNAUTHORIZED); }))
                .getStatusCode().value());
    }

    @Test
    public void expensiveWorkIsBoundedAndReleasesPermitAfterFailure() {
        assertEquals(429, assertThrows(ResponseStatusException.class,
                () -> limits.password(() -> limits.password(() -> OK))).getStatusCode().value());
        assertEquals(OK, limits.password(() -> OK));
    }
}
