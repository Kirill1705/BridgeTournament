package thor.bridge_tournament.core.port.output.repository;

import thor.bridge_tournament.core.port.output.TournamentTarget;

import java.util.UUID;
import java.util.List;

/** Persistent selection used by the bot and its local API. */
public interface CurrentTournamentRepository extends TournamentTarget {
    void lockSelection(UUID userId);
    void switchTd(UUID tournamentId, UUID tdId);
    void switchPlayer(UUID tournamentId, UUID playerId);

    void clearPlayers(UUID tournamentId, List<UUID> playerIds);

    boolean clearPlayer(UUID tournamentId, UUID playerId);

    boolean clearTd(UUID tournamentId, UUID tdId);
}
