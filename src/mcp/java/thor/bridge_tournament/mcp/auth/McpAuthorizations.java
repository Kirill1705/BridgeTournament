package thor.bridge_tournament.mcp.auth;

import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import thor.bridge_tournament.presentation.telegram.TelegramAccountTransferred;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Stores only digests of issued bearer tokens. */
public final class McpAuthorizations {
    private static final String TELEGRAM_CLIENT = "bridge-telegram";
    private final SecureRandom random = new SecureRandom();
    private final JdbcClient jdbc;
    private final String resource;

    public McpAuthorizations(JdbcClient jdbc, String resource) {
        this.jdbc = jdbc;
        this.resource = resource;
    }

    public String issue(String subject, String scope, String telegramUsername) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        jdbc.sql("""
                INSERT INTO mcp_access_tokens
                    (authorization_id, token_hash, client_id, principal_name, resource, scopes, issued_at, telegram_username, revoked)
                VALUES (?, ?, ?, ?, ?, ?, now(), ?, false)
                """).params(UUID.randomUUID().toString(), digest(token), TELEGRAM_CLIENT, subject, resource, scope, telegramUsername).update();
        return token;
    }

    public Optional<GrantedAccess> find(String token) {
        return jdbc.sql("""
                SELECT principal_name, scopes, telegram_username FROM mcp_access_tokens
                WHERE token_hash = ? AND resource = ? AND NOT revoked AND (expires_at IS NULL OR expires_at > now())
                """).params(digest(token), resource)
                .query((row, index) -> new GrantedAccess(row.getString("principal_name"),
                        List.of(row.getString("scopes").split(" ")), row.getString("telegram_username"))).optional();
    }

    @EventListener
    public void revokeReplacedSubjects(TelegramAccountTransferred change) {
        List<String> subjects = new ArrayList<>();
        subjects.add(McpPendingProfile.PREFIX + change.previousTelegramId());
        subjects.add(McpPendingProfile.PREFIX + change.newTelegramId());
        change.mergedProfile().ifPresent(id -> subjects.add(id.toString()));
        jdbc.sql("UPDATE mcp_access_tokens SET revoked = TRUE WHERE principal_name IN (:subjects) AND NOT revoked")
                .param("subjects", subjects).update();
    }

    private static byte[] digest(String bearer) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(bearer.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }

    public record GrantedAccess(String subject, List<String> scopes, String telegramUsername) {}
}
