package thor.bridge_tournament.infrastructure.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import thor.bridge_tournament.core.port.output.repository.TournamentActivityRepository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class TournamentActivityRepositoryImpl implements TournamentActivityRepository {
    private final NamedParameterJdbcTemplate jdbc;

    @Override
    public List<Event> list(UUID tournamentId, Integer boardNumber, UUID entryId, String kind, Instant since,
                            long beforeEvent, int limit) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("tournament", tournamentId).addValue("before", beforeEvent).addValue("limit", limit);
        StringBuilder sql = new StringBuilder("""
                SELECT id, happened_at, kind, board_number, entry_id, user_id, detail FROM tournament_activity
                WHERE tournament_id = :tournament AND id < :before
                """);
        if (boardNumber != null) {
            sql.append(" AND board_number = :board");
            params.addValue("board", boardNumber);
        }
        if (entryId != null) {
            sql.append(" AND entry_id = :entry");
            params.addValue("entry", entryId);
        }
        if (kind != null) {
            sql.append(" AND kind = :kind");
            params.addValue("kind", kind);
        }
        if (since != null) {
            sql.append(" AND happened_at >= :since");
            params.addValue("since", OffsetDateTime.ofInstant(since, ZoneOffset.UTC));
        }
        sql.append(" ORDER BY id DESC LIMIT :limit");
        return jdbc.query(sql.toString(), params, (row, index) -> new Event(row.getLong("id"),
                row.getObject("happened_at", OffsetDateTime.class).toString(), row.getString("kind"),
                row.getObject("board_number", Integer.class), row.getObject("entry_id", UUID.class),
                row.getObject("user_id", UUID.class), row.getString("detail")));
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void delivery(UUID entryId, UUID recipient, String channel, boolean delivered) {
        jdbc.update("""
                INSERT INTO tournament_activity(tournament_id, kind, board_number, entry_id, user_id, detail)
                SELECT DISTINCT n.tournament_id, :kind, b.number, e.id, :recipient, :channel
                FROM board_entries e
                JOIN boards b ON b.id = e.board_id
                JOIN tournament_node_entries ne ON ne.board_entry_id = e.id
                JOIN tournament_nodes n ON n.id = ne.node_id
                WHERE e.id = :entry
                """, Map.of("kind", delivered ? "DELIVERY_SENT" : "DELIVERY_FAILED",
                "recipient", recipient, "channel", channel, "entry", entryId));
    }
}
