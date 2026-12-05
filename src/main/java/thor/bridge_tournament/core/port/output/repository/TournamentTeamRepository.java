package thor.bridge_tournament.core.port.output.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface TournamentTeamRepository {
    List<Team> findByTournamentId(UUID tournamentId);

    void add(UUID tournamentId, Team team);

    void delete(UUID tournamentId, Collection<UUID> teamIds);

    record Team(UUID id, String name, UUID firstPairId, UUID secondPairId) {
        public boolean contains(UUID pairId) {
            return firstPairId.equals(pairId) || secondPairId.equals(pairId);
        }
    }
}
