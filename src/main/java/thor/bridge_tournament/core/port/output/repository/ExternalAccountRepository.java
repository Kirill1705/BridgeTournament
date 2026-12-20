package thor.bridge_tournament.core.port.output.repository;

import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.domain.identity.LinkedExternalAccount;

import java.util.Optional;
import java.util.List;
import java.util.UUID;

public interface ExternalAccountRepository {
    /** Serializes registration of this identity, including when it does not exist yet, until transaction completion. */
    Optional<UUID> findUserIdForUpdate(ExternalIdentity identity);

    void link(ExternalIdentity identity, UUID userId);

    void replaceIdentity(ExternalIdentity previous, ExternalIdentity replacement, UUID userId);

    /** Locks the provider's username namespace, including aliases that have not been claimed yet. */
    Optional<UUID> findPendingUserIdForUpdate(IdentityProvider provider, String username);

    Optional<String> findPendingUsernameForUpdate(UUID userId, IdentityProvider provider);

    Optional<UUID> findUserIdByUsername(IdentityProvider provider, String username);

    Optional<ExternalIdentity> findIdentityByUsername(IdentityProvider provider, String username);
    Optional<ExternalIdentity> findIdentityByUserId(UUID userId, IdentityProvider provider);

    List<LinkedExternalAccount> findLinkedAccounts(IdentityProvider provider, String afterExternalId, int limit);

    boolean hasAccount(UUID userId, IdentityProvider provider);

    void reserveUsername(UUID userId, IdentityProvider provider, String username);

    void removePendingUsername(IdentityProvider provider, String username);

    /** Updates the provider-scoped username and returns accounts whose stale username was released. */
    List<UUID> updateUsername(ExternalIdentity identity, String username);
}
