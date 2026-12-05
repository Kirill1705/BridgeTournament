package thor.bridge_tournament.infrastructure.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import thor.bridge_tournament.core.port.output.repository.TournamentTeamRepository;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class TournamentTeamRepositoryImpl implements TournamentTeamRepository {
    private final NamedParameterJdbcTemplate jdbc;

    @Override
    public List<Team> findByTournamentId(UUID tournamentId) {
        return jdbc.query("""
                SELECT id, name, first_pair_id, second_pair_id FROM tournament_teams
                WHERE tournament_id = :tournamentId ORDER BY name, id
                """, Map.of("tournamentId", tournamentId), (row, index) -> new Team(
                row.getObject("id", UUID.class), row.getString("name"),
                row.getObject("first_pair_id", UUID.class), row.getObject("second_pair_id", UUID.class)));
    }

    @Override
    public void add(UUID tournamentId, Team team) {
        jdbc.update("""
                INSERT INTO tournament_teams (id, tournament_id, name, first_pair_id, second_pair_id)
                VALUES (:id, :tournamentId, :name, :first, :second)
                """, Map.of("id", team.id(), "tournamentId", tournamentId, "name", team.name(),
                "first", team.firstPairId(), "second", team.secondPairId()));
    }

    @Override
    public void delete(UUID tournamentId, Collection<UUID> teamIds) {
        if (!teamIds.isEmpty()) {
            jdbc.update("DELETE FROM tournament_teams WHERE tournament_id = :tournamentId AND id IN (:teamIds)",
                    Map.of("tournamentId", tournamentId, "teamIds", teamIds));
        }
    }
}
