package thor.bridge_tournament.infrastructure.repository;

import jakarta.persistence.EntityManager;
import lombok.AllArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.domain.identity.LinkedExternalAccount;
import thor.bridge_tournament.core.port.output.repository.ExternalAccountRepository;

import java.util.Optional;
import java.util.List;
import java.util.UUID;
import java.util.Locale;

@Repository
@AllArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class ExternalAccountRepositoryImpl implements ExternalAccountRepository {
    private final JdbcTemplate jdbcTemplate;
    private final EntityManager entityManager;

    @Override
    public Optional<UUID> findUserIdForUpdate(ExternalIdentity identity) {
        // A row lock cannot protect a first login: there is no account row to lock yet.
        jdbcTemplate.queryForObject("SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(?, 0))",
                Integer.class, identity.provider().name() + ":" + identity.externalId());
        return jdbcTemplate.query("SELECT user_id FROM external_accounts WHERE provider = ? AND external_id = ?",
                (rs, row) -> rs.getObject("user_id", UUID.class), identity.provider().name(), identity.externalId())
                .stream().findFirst();
    }

    @Override
    public void link(ExternalIdentity identity, UUID userId) {
        // Flush a newly registered JPA user before inserting the referencing account through JDBC.
        entityManager.flush();
        jdbcTemplate.update("INSERT INTO external_accounts(provider, external_id, user_id) VALUES (?, ?, ?)",
                identity.provider().name(), identity.externalId(), userId);
    }

    @Override
    public void replaceIdentity(ExternalIdentity previous, ExternalIdentity replacement, UUID userId) {
        jdbcTemplate.update("UPDATE external_accounts SET external_id = ? WHERE provider = ? AND external_id = ? AND user_id = ?",
                replacement.externalId(), previous.provider().name(), previous.externalId(), userId);
    }

    private void lockUsernames(IdentityProvider provider) {
        jdbcTemplate.queryForObject("SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(?, 0))",
                Integer.class, "usernames:" + provider.name());
    }

    @Override
    public Optional<String> findPendingUsernameForUpdate(UUID userId, IdentityProvider provider) {
        lockUsernames(provider);
        return jdbcTemplate.query("SELECT username FROM pending_external_accounts WHERE user_id = ? AND provider = ? FOR UPDATE",
                (row, index) -> row.getString(1), userId, provider.name()).stream().findFirst();
    }

    @Override
    public Optional<UUID> findPendingUserIdForUpdate(IdentityProvider provider, String username) {
        lockUsernames(provider);
        return jdbcTemplate.query("""
                SELECT pending.user_id FROM pending_external_accounts pending
                JOIN users u ON u.id = pending.user_id AND u.removed = false
                WHERE pending.provider = ? AND pending.username = ? FOR UPDATE OF pending
                """, (row, index) -> row.getObject("user_id", UUID.class), provider.name(), username.toLowerCase(Locale.ROOT))
                .stream().findFirst();
    }

    @Override
    public Optional<UUID> findUserIdByUsername(IdentityProvider provider, String username) {
        return jdbcTemplate.query("""
                SELECT user_id FROM external_accounts
                WHERE provider = ? AND lower(ltrim(btrim(username), '@')) = lower(?)
                """, (row, index) -> row.getObject("user_id", UUID.class), provider.name(), username)
                .stream().findFirst();
    }

    @Override
    public Optional<ExternalIdentity> findIdentityByUsername(IdentityProvider provider, String username) {
        return jdbcTemplate.query("""
                SELECT ea.external_id FROM external_accounts ea
                JOIN users u ON u.id = ea.user_id AND u.removed = false
                WHERE ea.provider = ? AND lower(ltrim(btrim(ea.username), '@')) = lower(?)
                """, (row, index) -> new ExternalIdentity(provider, row.getString("external_id")), provider.name(), username)
                .stream().findFirst();
    }

    @Override
    public Optional<ExternalIdentity> findIdentityByUserId(UUID userId, IdentityProvider provider) {
        List<ExternalIdentity> linked = jdbcTemplate.query("""
                SELECT ea.external_id FROM external_accounts ea
                JOIN users u ON u.id = ea.user_id AND u.removed = false
                WHERE ea.user_id = ? AND ea.provider = ?
                """, (row, index) -> new ExternalIdentity(provider, row.getString("external_id")), userId, provider.name());
        return linked.size() == 1 ? Optional.of(linked.getFirst()) : Optional.empty();
    }

    @Override
    public List<LinkedExternalAccount> findLinkedAccounts(IdentityProvider provider, String afterExternalId, int limit) {
        return jdbcTemplate.query("""
                SELECT ea.external_id, ea.username
                FROM external_accounts ea
                JOIN users u ON u.id = ea.user_id AND u.removed = false
                WHERE ea.provider = ? AND ea.external_id > ?
                ORDER BY ea.external_id
                LIMIT ?
                """, (row, index) -> new LinkedExternalAccount(new ExternalIdentity(provider, row.getString("external_id")),
                row.getString("username")), provider.name(), afterExternalId, limit);
    }

    @Override
    public boolean hasAccount(UUID userId, IdentityProvider provider) {
        return Boolean.TRUE.equals(jdbcTemplate.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM external_accounts WHERE user_id = ? AND provider = ?)", Boolean.class, userId, provider.name()));
    }

    @Override
    public void reserveUsername(UUID userId, IdentityProvider provider, String username) {
        entityManager.flush();
        jdbcTemplate.update("DELETE FROM pending_external_accounts WHERE provider = ? AND user_id = ?", provider.name(), userId);
        jdbcTemplate.update("INSERT INTO pending_external_accounts(provider, username, user_id) VALUES (?, ?, ?)",
                provider.name(), username.toLowerCase(Locale.ROOT), userId);
    }

    @Override
    public void removePendingUsername(IdentityProvider provider, String username) {
        jdbcTemplate.update("DELETE FROM pending_external_accounts WHERE provider = ? AND username = ?",
                provider.name(), username.toLowerCase(Locale.ROOT));
    }

    @Override
    public List<UUID> updateUsername(ExternalIdentity identity, String username) {
        // Serialize alias transfers before flushing profile changes, including simultaneous renames.
        lockUsernames(identity.provider());
        entityManager.flush();
        List<UUID> displaced = username == null ? List.<UUID>of() : jdbcTemplate.query("""
                UPDATE external_accounts SET username = NULL
                WHERE provider = ? AND external_id <> ?
                    AND lower(ltrim(btrim(username), '@')) = lower(?)
                RETURNING user_id
                """, (rs, row) -> rs.getObject("user_id", UUID.class),
                identity.provider().name(), identity.externalId(), username);
        jdbcTemplate.update("UPDATE external_accounts SET username = ? WHERE provider = ? AND external_id = ?",
                username, identity.provider().name(), identity.externalId());
        return displaced;
    }
}
