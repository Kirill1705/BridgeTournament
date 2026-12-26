package thor.bridge_tournament.infrastructure.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import thor.bridge_tournament.core.domain.tournament.CountType;
import thor.bridge_tournament.core.exception.ResourceNotFoundException;
import thor.bridge_tournament.core.port.dto.movement.MovementTemplateDto;
import thor.bridge_tournament.infrastructure.jpa.repository.MovementJpaRepository;
import thor.bridge_tournament.infrastructure.mapping.MovementMapper;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The website and MCP share the same director membership and template visibility rules. */
@Repository
@RequiredArgsConstructor
public class DirectorCatalog {
    private static final String PAIRS = "pairs_count";
    private static final String ROUNDS = "rounds_count";
    private final JdbcTemplate jdbc;
    private final MovementJpaRepository movements;

    public List<TournamentItem> tournaments(UUID actor) {
        Map<UUID, TournamentItem> items = new LinkedHashMap<>();
        jdbc.query("""
                SELECT t.id, t.name, t.created_at, t.status, t.count_type, u.surname, u.name AS first_name
                FROM tournament_tds mine
                JOIN tournaments t ON t.id = mine.tournament_id AND NOT t.removed
                JOIN tournament_tds td ON td.tournament_id = t.id
                JOIN users u ON u.id = td.td_id AND NOT u.removed
                WHERE mine.td_id = ?
                ORDER BY t.created_at DESC, t.id, u.surname, u.name
                """, row -> {
            UUID id = row.getObject("id", UUID.class);
            if (!items.containsKey(id)) {
                items.put(id, new TournamentItem(id, row.getString("name"), row.getTimestamp("created_at").toInstant(),
                        row.getString("status"), CountType.valueOf(row.getString("count_type")).getFormatStandardName(),
                        new ArrayList<>()));
            }
            items.get(id).directors().add(new Name(row.getString("surname"), row.getString("first_name")));
        }, actor);
        return List.copyOf(items.values());
    }

    public List<TemplateItem> templates(UUID actor, Integer pairs, Integer rounds, Boolean team) {
        String type = team == null ? null : team ? "team_round_robin" : "howell";
        return jdbc.query("""
                SELECT id, type, pairs_count, rounds_count, description, author_label, author_id IS NOT NULL AS personal
                FROM movements WHERE (author_id IS NULL OR author_id = ?)
                AND pairs_count = coalesce(?, pairs_count) AND rounds_count = coalesce(?, rounds_count)
                AND type = coalesce(?, type)
                ORDER BY personal DESC, pairs_count, rounds_count, type, description, id
                """, (row, index) -> new TemplateItem(row.getObject("id", UUID.class), row.getString("type"), row.getInt(PAIRS),
                row.getInt(ROUNDS), row.getString("description"), row.getString("author_label"), row.getBoolean("personal")),
                actor, pairs, rounds, type);
    }

    public MovementTemplateDto template(UUID actor, UUID id) {
        return movements.findById(id)
                .filter(row -> row.getAuthorId() == null || row.getAuthorId().equals(actor))
                .map(row -> new MovementTemplateDto(id, row.getAuthorId(), row.getAuthorLabel(), row.getDescription(),
                        MovementMapper.toDto(row)))
                .orElseThrow(() -> new ResourceNotFoundException("Шаблон движения не найден."));
    }

    public record Name(String surname, String name) {}
    public record TournamentItem(UUID id, String name, Instant createdAt, String status, String countType, List<Name> directors) {}
    public record TemplateItem(UUID id, String type, int pairsCount, int roundsCount, String description, String authorLabel,
                               boolean personal) {}
}
