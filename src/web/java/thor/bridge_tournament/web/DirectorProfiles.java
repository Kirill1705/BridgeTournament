package thor.bridge_tournament.web;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import thor.bridge_tournament.core.port.dto.UserDto;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@Component
public class DirectorProfiles {
    private static final Logger LOG = LoggerFactory.getLogger(DirectorProfiles.class);
    private static final int LIMIT = 20;
    private static final String BY_NAME = """
            SELECT u.*, u.username AS handle, lower(btrim(u.surname)) AS match_key FROM users u
            WHERE starts_with(lower(btrim(u.surname) || ' ' || btrim(u.name)), lower(:prefix))
            """;
    private static final String BY_HANDLE = """
            SELECT u.*, min(a.handle) AS handle, min(lower(a.handle)) AS match_key FROM users u
            JOIN (
                SELECT user_id, ltrim(btrim(username), '@') AS handle FROM external_accounts
                WHERE provider = 'TELEGRAM' AND starts_with(lower(ltrim(btrim(username), '@')), lower(:prefix))
                UNION ALL
                SELECT user_id, username FROM pending_external_accounts
                WHERE provider = 'TELEGRAM' AND starts_with(username, lower(:prefix))
            ) a ON a.user_id = u.id GROUP BY u.id
            """;
    private final NamedParameterJdbcTemplate jdbc;

    public DirectorProfiles(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Matches search(UUID actor, UUID tournamentId, String query) {
        String prefix = query.strip();
        boolean handle = prefix.startsWith("@");
        if (handle) prefix = prefix.substring(1).strip();
        if (prefix.isEmpty()) return new Matches(List.of(), false);
        String sql = "SELECT * FROM (" + (handle ? BY_HANDLE : BY_NAME) + """
                ) profiles WHERE NOT removed AND (externally_available OR scope_tournament_id = :tournament)
                ORDER BY (match_key = lower(:prefix)) DESC, lower(surname), lower(name), id
                LIMIT :limit
                """;
        List<UserDto> users = jdbc.query(sql, Map.of("prefix", prefix, "tournament", tournamentId, "limit", LIMIT + 1),
                (row, index) -> new UserDto(row.getObject("id", UUID.class), row.getString("handle"),
                        row.getString("name"), row.getString("surname"), row.getDouble("sport_category"),
                        row.getBoolean("externally_available"), row.getObject("scope_tournament_id", UUID.class)));
        boolean more = users.size() > LIMIT;
        LOG.info("web_profile_search actor_id={} tournament_id={} by_handle={} prefix_length={} matches={} more={}",
                actor, tournamentId, handle, prefix.length(), Math.min(users.size(), LIMIT), more);
        return new Matches(more ? users.subList(0, LIMIT) : users, more);
    }

    public record Matches(List<UserDto> items, boolean more) {}
}
