package thor.bridge_tournament.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.infrastructure.repository.DirectorCatalog;
import thor.bridge_tournament.infrastructure.repository.DirectorCatalog.TournamentItem;
import thor.bridge_tournament.localapi.security.ActorId;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/director/tournaments")
public class DirectorIndexController {
    private static final Logger LOG = LoggerFactory.getLogger(DirectorIndexController.class);
    private final DirectorCatalog catalog;
    private final TournamentService tournaments;

    public DirectorIndexController(DirectorCatalog catalog, TournamentService tournaments) {
        this.catalog = catalog;
        this.tournaments = tournaments;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public Index list(@ActorId UUID actor) {
        List<TournamentItem> items = catalog.tournaments(actor);
        LOG.info("web_director_index actor_id={} count={}", actor, items.size());
        return new Index(items);
    }

    @PostMapping
    @Transactional
    public Created create(@ActorId UUID actor, @RequestBody @Valid Creation input) {
        UUID id = tournaments.createWebTournament(actor, input.countType(), input.name().strip());
        LOG.info("web_director_created actor_id={} tournament_id={}", actor, id);
        return new Created(id);
    }

    public record Created(UUID id) {}
    public record Index(List<TournamentItem> items) {}
    public record Creation(@NotBlank String name, @NotNull @Pattern(regexp = "MP|IMP") String countType) {}
}
