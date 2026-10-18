package thor.bridge_tournament.core.port.output.repository;

import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.port.dto.UserTournamentContextDto;

import java.util.Collection;
import java.util.Map;

public interface UserContextRepository {
    /** Reads completed profiles and both current tournament roles in bulk without creating or updating users. */
    Map<ExternalIdentity, UserTournamentContextDto> getTournamentContexts(Collection<ExternalIdentity> identities);
}
