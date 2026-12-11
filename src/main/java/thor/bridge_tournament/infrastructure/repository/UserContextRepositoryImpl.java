package thor.bridge_tournament.infrastructure.repository;

import lombok.AllArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.domain.settings.SettingKey;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.port.dto.UserTournamentContextDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentContextDto;
import thor.bridge_tournament.core.port.output.repository.UserContextRepository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.List;

@Repository
@AllArgsConstructor
public class UserContextRepositoryImpl implements UserContextRepository {
    private final NamedParameterJdbcTemplate jdbc;

    @Override
    public Map<ExternalIdentity, UserTournamentContextDto> getTournamentContexts(Collection<ExternalIdentity> identities) {
        Set<ExternalIdentity> requested = Set.copyOf(identities);
        if (requested.isEmpty()) {
            return Map.of();
        }
        var conditions = new ArrayList<String>();
        var parameters = new MapSqlParameterSource("teamsKey", SettingKey.TEAMS_ENABLED.name());
        for (IdentityProvider provider : IdentityProvider.values()) {
            List<String> ids = requested.stream().filter(identity -> identity.provider() == provider).map(ExternalIdentity::externalId).toList();
            if (!ids.isEmpty()) {
                String key = provider.name();
                conditions.add("(ea.provider = :provider_" + key + " AND ea.external_id IN (:ids_" + key + "))");
                parameters.addValue("provider_" + key, key).addValue("ids_" + key, ids);
            }
        }
        String query = """
                SELECT ea.provider, ea.external_id, u.id AS user_id, u.name, u.surname,
                       player.id AS player_id, player.status AS player_status, EXISTS (SELECT 1 FROM tournament_nodes tn JOIN tournament_node_boards tnb ON tnb.node_id = tn.id
                               WHERE tn.tournament_id = player.id AND tn.round > 0) AS player_movement,
                       player_team.value = 'true'::jsonb AS player_teams, paired.has_pair AS player_paired,
                       EXISTS (SELECT 1 FROM tournament_nodes tn JOIN tournament_node_boards tnb ON tnb.node_id = tn.id
                               WHERE tn.tournament_id = player.id AND tn.round > 0 AND tn.team_movement) AS player_team_movement,
                       director.id AS director_id, director.status AS director_status, EXISTS (SELECT 1 FROM tournament_nodes tn JOIN tournament_node_boards tnb ON tnb.node_id = tn.id
                               WHERE tn.tournament_id = director.id AND tn.round > 0) AS director_movement,
                       director_team.value = 'true'::jsonb AS director_teams, false AS director_paired,
                       EXISTS (SELECT 1 FROM tournament_nodes tn JOIN tournament_node_boards tnb ON tnb.node_id = tn.id
                               WHERE tn.tournament_id = director.id AND tn.round > 0 AND tn.team_movement) AS director_team_movement
                FROM external_accounts ea
                JOIN users u ON u.id = ea.user_id AND u.removed = false
                LEFT JOIN users_current uc ON uc.user_id = u.id
                LEFT JOIN LATERAL (
                    SELECT true AS has_pair FROM tournament_pairs tp JOIN pairs p ON p.id = tp.pair_id
                    WHERE tp.tournament_id = uc.player AND (p.first_player_id = u.id OR p.second_player_id = u.id)
                    LIMIT 1
                ) paired ON true
                LEFT JOIN tournaments player ON player.id = uc.player AND player.removed = false
                    AND (EXISTS (SELECT 1 FROM tournament_players tp WHERE tp.tournament_id = player.id AND tp.player_id = u.id)
                        OR paired.has_pair)
                LEFT JOIN tournaments director ON director.id = uc.td AND director.removed = false
                    AND EXISTS (SELECT 1 FROM tournament_tds td WHERE td.tournament_id = director.id AND td.td_id = u.id)
                LEFT JOIN tournament_settings player_team ON player_team.tournament_id = player.id AND player_team.setting_key = :teamsKey
                LEFT JOIN tournament_settings director_team ON director_team.tournament_id = director.id AND director_team.setting_key = :teamsKey
                WHERE
                """ + String.join(" OR ", conditions);
        return jdbc.query(query, parameters, rows -> {
            var contexts = new HashMap<ExternalIdentity, UserTournamentContextDto>();
            while (rows.next()) {
                String name = rows.getString("name");
                String surname = rows.getString("surname");
                if (name == null || name.isBlank() || surname == null || surname.isBlank()) {
                    continue;
                }
                var identity = new ExternalIdentity(IdentityProvider.valueOf(rows.getString("provider")), rows.getString("external_id"));
                contexts.put(identity, new UserTournamentContextDto(rows.getObject("user_id", UUID.class),
                        tournament(rows, "player"), tournament(rows, "director")));
            }
            return contexts;
        });
    }

    private TournamentContextDto tournament(ResultSet row, String prefix) throws SQLException {
        UUID id = row.getObject(prefix + "_id", UUID.class);
        return id == null ? null : new TournamentContextDto(id, TournamentStatus.valueOf(row.getString(prefix + "_status")),
                row.getBoolean(prefix + "_movement"), row.getBoolean(prefix + "_teams"), row.getBoolean(prefix + "_paired"),
                row.getBoolean(prefix + "_team_movement"));
    }
}
