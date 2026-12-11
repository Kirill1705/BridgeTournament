package thor.bridge_tournament.mcp;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import thor.bridge_tournament.mcp.auth.McpLoginRequests;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class McpLoginRequestsTests {
    @Test
    public void consentRemainsAvailableAfterTheOldFiveMinuteLimit() {
        Instant start = Instant.parse("2026-12-06T12:00:00Z");
        Clock clock = mock(Clock.class);
        when(clock.instant()).thenReturn(start);
        McpLoginRequests logins = new McpLoginRequests(clock, Duration.ofHours(1));
        MockHttpServletRequest browser = new MockHttpServletRequest();
        browser.setQueryString("state=state");
        assertTrue(logins.start(browser, "Test Client", "http://127.0.0.1:8090/callback", "state", null));

        when(clock.instant()).thenReturn(start.plus(Duration.ofMinutes(50)));
        assertNotNull(logins.browserView(browser));
        when(clock.instant()).thenReturn(start.plus(Duration.ofHours(1)));
        assertNull(logins.browserView(browser));
    }
}
