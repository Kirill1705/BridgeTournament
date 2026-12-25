package thor.bridge_tournament.core.port.output;

import java.util.Optional;
import java.util.UUID;

/** Resolves the tournament for an operation independently of how the caller chose it. */
public interface TournamentTarget {
    Optional<UUID> getTournamentIdByTd(UUID tdId);
    Optional<UUID> getTournamentIdByPlayer(UUID playerId);
}
