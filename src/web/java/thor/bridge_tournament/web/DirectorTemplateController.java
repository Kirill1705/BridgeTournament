package thor.bridge_tournament.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import thor.bridge_tournament.core.domain.movement.MovementBodyNode;
import thor.bridge_tournament.core.domain.movement.MovementBodyRows;
import thor.bridge_tournament.core.exception.ResourceNotFoundException;
import thor.bridge_tournament.core.port.dto.movement.MovementDto;
import thor.bridge_tournament.core.port.dto.movement.MovementTemplateDto;
import thor.bridge_tournament.core.port.input.MovementService;
import thor.bridge_tournament.localapi.security.ActorId;
import thor.bridge_tournament.presentation.html.HtmlMovementCreator;
import thor.bridge_tournament.web.DirectorMovementController.TemplateInput;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.UUID;

/** Global and own templates only. No tournament selection or administrative writes. */
@RestController
@RequestMapping("/api/director/templates")
public class DirectorTemplateController {
    private static final Logger LOG = LoggerFactory.getLogger(DirectorTemplateController.class);
    private static final String VISIBLE = " FROM movements WHERE (author_id IS NULL OR author_id = ?) ";
    private static final String PAIRS = "pairs_count";
    private static final String ROUNDS = "rounds_count";
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final MovementService movements;
    private final HtmlMovementCreator html;

    public DirectorTemplateController(JdbcTemplate jdbc, ObjectMapper json, MovementService movements, HtmlMovementCreator html) {
        this.jdbc = jdbc;
        this.json = json;
        this.movements = movements;
        this.html = html;
    }

    @GetMapping
    public List<Item> search(@ActorId UUID actor, @RequestParam(required = false) @Positive Integer pairs,
                             @RequestParam(required = false) @Positive Integer rounds,
                             @RequestParam(required = false) Boolean team) {
        String type = team == null ? null : team ? "team_round_robin" : "howell";
        List<Item> items = jdbc.query("""
                SELECT id, type, pairs_count, rounds_count, description, author_label, author_id IS NOT NULL AS personal
                """ + VISIBLE + """
                AND pairs_count = coalesce(?, pairs_count) AND rounds_count = coalesce(?, rounds_count)
                AND type = coalesce(?, type)
                ORDER BY personal DESC, pairs_count, rounds_count, type, description, id
                """, (row, index) -> new Item(row.getObject("id", UUID.class), row.getString("type"), row.getInt(PAIRS),
                row.getInt(ROUNDS), row.getString("description"), row.getString("author_label"), row.getBoolean("personal")),
                actor, pairs, rounds, type);
        LOG.info("web_template_search actor_id={} pairs={} rounds={} team={} matches={}", actor, pairs, rounds, team, items.size());
        return items;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public void create(@ActorId UUID actor, @RequestBody @Valid TemplateInput input) {
        input.save(movements, actor);
    }

    @GetMapping("/{id}")
    public List<MovementBodyNode> meetings(@ActorId UUID actor, @PathVariable UUID id) {
        return template(actor, id).movement().body();
    }

    @GetMapping("/{id}/html")
    public ResponseEntity<byte[]> preview(@ActorId UUID actor, @PathVariable UUID id) {
        return DirectorMovementController.document(html.createTemplate(template(actor, id)));
    }

    @GetMapping("/{id}/json")
    public ResponseEntity<byte[]> export(@ActorId UUID actor, @PathVariable UUID id) {
        return DirectorMovementController.jsonFile(template(actor, id));
    }

    private MovementTemplateDto template(UUID actor, UUID id) {
        LOG.info("web_template_read actor_id={} template_id={}", actor, id);
        return jdbc.query("SELECT *" + VISIBLE + "AND id = ?", (row, index) -> {
            int pairs = row.getInt(PAIRS);
            int[][] rows = json.readValue(row.getString("body"), int[][].class);
            return new MovementTemplateDto(id, row.getObject("author_id", UUID.class), row.getString("author_label"),
                    row.getString("description"), new MovementDto(row.getString("type"), row.getInt(ROUNDS), pairs,
                    MovementBodyRows.decode(rows, pairs)));
        }, actor, id).stream().findFirst().orElseThrow(() -> new ResourceNotFoundException("Шаблон движения не найден."));
    }

    public record Item(UUID id, String type, int pairsCount, int roundsCount, String description, String authorLabel,
                       boolean personal) {}
}
