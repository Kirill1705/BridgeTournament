package thor.bridge_tournament.core.port.output.repository;

import java.util.Optional;
import java.util.UUID;

public interface DirectorInvitationRepository {
    record Target(UUID id, String name) {}

    void save(UUID token, UUID tournamentId, UUID directorId, long telegramId);

    /** Lock the active tournament and consume the invitation only for its current director and original account. */
    Optional<Target> consume(UUID token, UUID directorId, long telegramId);
}
