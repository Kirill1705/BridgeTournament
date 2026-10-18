package thor.bridge_tournament.core.port.input;

import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.port.dto.UserDto;

import java.util.Optional;
import java.util.UUID;

public interface UserIdentityService {
    /** Resolves a completed profile without creating one. Username is display metadata only. */
    Optional<UUID> resolve(ExternalIdentity identity, String username);

    /** Explicitly registers or updates a completed profile for the authenticated external account. */
    UUID register(ExternalIdentity identity, UserDto profile);
}
