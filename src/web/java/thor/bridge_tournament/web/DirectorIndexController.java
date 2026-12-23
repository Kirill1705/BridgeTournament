package thor.bridge_tournament.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import thor.bridge_tournament.core.domain.tournament.CountType;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.localapi.security.ActorId;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/director/tournaments")
public class DirectorIndexController {
    private static final Logger LOG = LoggerFactory.getLogger(DirectorIndexController.class);
    private final JdbcTemplate jdbc;
    private final TournamentService tournaments;

    public DirectorIndexController(JdbcTemplate jdbc, TournamentService tournaments) {
        this.jdbc = jdbc;
        this.tournaments = tournaments;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public Index list(@ActorId UUID actor) {
        Map<UUID, Item> items = new LinkedHashMap<>();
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
                items.put(id, new Item(id, row.getString("name"), row.getTimestamp("created_at").toInstant(),
                        row.getString("status"), CountType.valueOf(row.getString("count_type")).getFormatStandardName(),
                        new ArrayList<>()));
            }
            items.get(id).directors().add(new Name(row.getString("surname"), row.getString("first_name")));
        }, actor);
        LOG.info("web_director_index actor_id={} count={}", actor, items.size());
        return new Index(List.copyOf(items.values()));
    }

    @PostMapping
    @Transactional
    public Created create(@ActorId UUID actor, @RequestBody @Valid Creation input) {
        UUID id = tournaments.createUnboundTournament(actor, input.countType(), input.name().strip());
        LOG.info("web_director_created actor_id={} tournament_id={}", actor, id);
        return new Created(id);
    }

    public record Created(UUID id) {}
    public record Name(String surname, String name) {}
    public record Item(UUID id, String name, Instant createdAt, String status, String countType, List<Name> directors) {}
    public record Index(List<Item> items) {}
    public record Creation(@NotBlank String name, @NotNull @Pattern(regexp = "MP|IMP") String countType) {}
}
