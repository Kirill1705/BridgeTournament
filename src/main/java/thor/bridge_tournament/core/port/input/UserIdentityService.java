package thor.bridge_tournament.core.port.input;

import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.domain.identity.LinkedExternalAccount;
import thor.bridge_tournament.core.domain.player.ProfileField;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.UserTournamentContextDto;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public interface UserIdentityService {
    /** Resolves a completed profile, consuming an explicitly reserved username if present; never creates a profile. */
    Optional<UUID> resolve(ExternalIdentity identity, String username);

    /** Explicitly registers or updates a completed profile for the authenticated external account. */
    UUID register(ExternalIdentity identity, UserDto profile);

    UserDto getProfile(UUID userId, ExternalIdentity identity);

    UserDto updateProfile(UUID userId, ExternalIdentity identity, ProfileField field, String input);

    /** For adapters that authenticate the internal UUID directly, without an external account. */
    UserDto getOwnProfile(UUID authenticatedUserId);

    UserDto updateOwnProfile(UUID authenticatedUserId, ProfileField field, String input);

    Optional<UUID> transferTelegramAccount(UUID userId, long previousTelegramId, long newTelegramId, String username);

    /** Reserves an external username for an existing profile; the real external ID is linked on first contact. */
    void linkByUsername(UUID userId, IdentityProvider provider, String username);

    /** Both the existing profile and the external identity must have been authenticated by the adapter. */
    void linkVerifiedAccount(UUID userId, ExternalIdentity identity, String username);

    /** Finds the stable external identity behind an existing profile's current recorded username. */
    Optional<ExternalIdentity> findLinkedAccount(IdentityProvider provider, String username);
    Optional<ExternalIdentity> findLinkedAccount(UUID userId, IdentityProvider provider);

    List<LinkedExternalAccount> listLinkedAccounts(IdentityProvider provider, String afterExternalId, int limit);

    /** Unknown or incomplete profiles are absent from the result; this method never registers users. */
    Map<ExternalIdentity, UserTournamentContextDto> getTournamentContexts(Collection<ExternalIdentity> identities);
}
