package thor.bridge_tournament.mcp.auth;

import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.server.authorization.InMemoryOAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationCode;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenClaimNames;
import thor.bridge_tournament.presentation.telegram.TelegramAccountTransferred;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Keeps one-time codes in memory and stores only digests of issued bearer tokens. */
public final class McpAuthorizations implements OAuth2AuthorizationService {
    private static final String COLUMNS = """
            SELECT authorization_id, client_id, principal_name, resource, scopes,
                   issued_at, expires_at, telegram_username, revoked
            FROM mcp_access_tokens
            """;
    private final InMemoryOAuth2AuthorizationService codes = new InMemoryOAuth2AuthorizationService();
    private final Map<String, Instant> exchangedCodes = new HashMap<>();
    private final JdbcClient jdbc;
    private final RegisteredClientRepository clients;

    public McpAuthorizations(JdbcClient jdbc, RegisteredClientRepository clients) {
        this.jdbc = jdbc;
        this.clients = clients;
    }

    @Override
    public void save(OAuth2Authorization authorization) {
        OAuth2Authorization.Token<OAuth2AccessToken> access = authorization.getAccessToken();
        if (access != null) saveAccess(authorization, access);
        saveCode(authorization, access != null);
    }

    private void saveAccess(OAuth2Authorization authorization, OAuth2Authorization.Token<OAuth2AccessToken> access) {
        OAuth2AccessToken token = access.getToken();
        Map<String, Object> claims = access.getClaims();
        if (claims == null || !(claims.get(OAuth2TokenClaimNames.AUD) instanceof List<?> audience)
                || audience.size() != 1 || !(audience.getFirst() instanceof String resource)) {
            throw new IllegalStateException("MCP access token must have one resource");
        }
        int updated = jdbc.sql("""
                INSERT INTO mcp_access_tokens (authorization_id, token_hash, client_id, principal_name,
                    resource, scopes, issued_at, expires_at, telegram_username, revoked)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (authorization_id) DO UPDATE
                    SET revoked = mcp_access_tokens.revoked OR EXCLUDED.revoked
                    WHERE mcp_access_tokens.token_hash = EXCLUDED.token_hash
                """).params(authorization.getId(), digest(token.getTokenValue()), authorization.getRegisteredClientId(),
                authorization.getPrincipalName(), resource, String.join(" ", token.getScopes()), Timestamp.from(token.getIssuedAt()),
                token.getExpiresAt() == null ? null : Timestamp.from(token.getExpiresAt()),
                claims.get(McpSecurity.PENDING_USERNAME), access.isInvalidated()).update();
        if (updated != 1) throw new OAuth2AuthenticationException(new OAuth2Error(OAuth2ErrorCodes.INVALID_GRANT));
    }

    private synchronized void saveCode(OAuth2Authorization authorization, boolean exchanged) {
        Instant now = Instant.now();
        exchangedCodes.entrySet().removeIf(entry -> {
            if (entry.getValue().isAfter(now)) return false;
            OAuth2Authorization expired = codes.findById(entry.getKey());
            if (expired != null) codes.remove(expired);
            return true;
        });
        OAuth2Authorization.Token<OAuth2AuthorizationCode> code = authorization.getToken(OAuth2AuthorizationCode.class);
        if (code == null || !code.getToken().getExpiresAt().isAfter(now)) return;
        codes.save(authorization);
        if (exchanged) exchangedCodes.put(authorization.getId(), code.getToken().getExpiresAt());
    }

    @Override
    public synchronized void remove(OAuth2Authorization authorization) {
        jdbc.sql("UPDATE mcp_access_tokens SET revoked = TRUE WHERE authorization_id = ?")
                .param(authorization.getId()).update();
        codes.remove(authorization);
        exchangedCodes.remove(authorization.getId());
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

    @Override
    public OAuth2Authorization findById(String id) {
        OAuth2Authorization recent = codes.findById(id);
        if (recent != null) return recent;
        // After restart the original bearer can only be supplied by its holder.
        return jdbc.sql(COLUMNS + "WHERE authorization_id = ? AND NOT revoked").param(id)
                .query(TokenRow.class).optional().map(row -> authorization(row, null)).orElse(null);
    }

    @Override
    public OAuth2Authorization findByToken(String token, OAuth2TokenType type) {
        if (type == null || OAuth2TokenType.ACCESS_TOKEN.equals(type)) {
            OAuth2Authorization stored = jdbc.sql(COLUMNS + "WHERE token_hash = ?").param(digest(token))
                    .query(TokenRow.class).optional().map(row -> authorization(row, token)).orElse(null);
            if (stored != null || type != null) return stored;
        }
        return codes.findByToken(token, type);
    }

    private OAuth2Authorization authorization(TokenRow row, String bearer) {
        RegisteredClient client = clients.findById(row.clientId());
        if (client == null) return null;
        Set<String> scopes = Set.of(row.scopes().split(" "));
        OAuth2Authorization.Builder result = OAuth2Authorization.withRegisteredClient(client).id(row.authorizationId())
                .principalName(row.principalName()).authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .authorizedScopes(scopes);
        if (bearer != null) {
            Instant issued = row.issuedAt().toInstant();
            Instant expires = row.expiresAt() == null ? null : row.expiresAt().toInstant();
            Map<String, Object> claims = new HashMap<>();
            claims.put(OAuth2TokenClaimNames.AUD, List.of(row.resource()));
            claims.put(OAuth2TokenClaimNames.SUB, row.principalName());
            claims.put(OAuth2TokenClaimNames.IAT, issued);
            if (expires != null) claims.put(OAuth2TokenClaimNames.EXP, expires);
            if (row.telegramUsername() != null) claims.put(McpSecurity.PENDING_USERNAME, row.telegramUsername());
            result.token(new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, bearer, issued, expires, scopes), metadata -> {
                metadata.put(OAuth2Authorization.Token.CLAIMS_METADATA_NAME, claims);
                metadata.put(OAuth2Authorization.Token.INVALIDATED_METADATA_NAME, row.revoked());
            });
        }
        return result.build();
    }

    private static byte[] digest(String bearer) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(bearer.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private record TokenRow(String authorizationId, String clientId, String principalName, String resource, String scopes,
                            OffsetDateTime issuedAt, OffsetDateTime expiresAt, String telegramUsername, boolean revoked) {}
}
