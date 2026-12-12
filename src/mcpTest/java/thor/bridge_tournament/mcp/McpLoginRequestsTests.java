package thor.bridge_tournament.mcp;

import org.junit.jupiter.api.Test;
import thor.bridge_tournament.mcp.auth.McpLoginRequests;
import thor.bridge_tournament.mcp.auth.McpSecurity;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class McpLoginRequestsTests {
    @Test
    public void pendingPollsAreThrottledAndExpiredApprovalCannotIssueAToken() {
        Instant now = Instant.parse("2026-12-06T12:00:00Z");
        Clock clock = mock(Clock.class);
        when(clock.instant()).thenReturn(now);
        McpLoginRequests logins = new McpLoginRequests(clock, Duration.ofMinutes(5));
        McpLoginRequests.Challenge request = logins.start("test_user", McpSecurity.READ_SCOPE).orElseThrow();

        assertTrue(logins.start("test_user", McpSecurity.READ_SCOPE).isEmpty());
        assertEquals("authorization_pending", logins.exchange(request.deviceCode(), this::unexpectedIssue).error());
        assertEquals("slow_down", logins.exchange(request.deviceCode(), this::unexpectedIssue).error());
        when(clock.instant()).thenReturn(now.plusSeconds(McpLoginRequests.POLL_INTERVAL_SECONDS));
        assertEquals("authorization_pending", logins.exchange(request.deviceCode(), this::unexpectedIssue).error());
        assertTrue(logins.bindRecipient(request.id(), 42L, UUID.randomUUID()));
        assertTrue(logins.decide(request.id(), 42L, true));

        when(clock.instant()).thenReturn(now.plus(Duration.ofMinutes(5)));
        assertEquals("expired_token", logins.exchange(request.deviceCode(), this::unexpectedIssue).error());
        assertFalse(logins.decide(request.id(), 42L, true));
        assertTrue(logins.start("test_user", McpSecurity.READ_SCOPE).isPresent());
    }

    private Optional<String> unexpectedIssue(McpLoginRequests.Grant grant) {
        throw new AssertionError("The request must not issue a token");
    }
}
