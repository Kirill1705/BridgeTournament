package thor.bridge_tournament.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import thor.bridge_tournament.core.domain.movement.MovementBodyNode;
import thor.bridge_tournament.core.port.dto.movement.MovementTemplateDto;
import thor.bridge_tournament.core.port.input.MovementService;
import thor.bridge_tournament.infrastructure.repository.DirectorCatalog;
import thor.bridge_tournament.infrastructure.repository.DirectorCatalog.TemplateItem;
import thor.bridge_tournament.localapi.security.ActorId;
import thor.bridge_tournament.presentation.html.HtmlMovementCreator;
import thor.bridge_tournament.web.DirectorMovementController.TemplateInput;

import java.util.List;
import java.util.UUID;

/** Global and own templates only. No tournament selection or administrative writes. */
@RestController
@RequestMapping("/api/director/templates")
public class DirectorTemplateController {
    private static final Logger LOG = LoggerFactory.getLogger(DirectorTemplateController.class);
    private final DirectorCatalog catalog;
    private final MovementService movements;
    private final HtmlMovementCreator html;

    public DirectorTemplateController(DirectorCatalog catalog, MovementService movements, HtmlMovementCreator html) {
        this.catalog = catalog;
        this.movements = movements;
        this.html = html;
    }

    @GetMapping
    public List<TemplateItem> search(@ActorId UUID actor, @RequestParam(required = false) @Positive Integer pairs,
                             @RequestParam(required = false) @Positive Integer rounds,
                             @RequestParam(required = false) Boolean team) {
        List<TemplateItem> items = catalog.templates(actor, pairs, rounds, team);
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
        return catalog.template(actor, id);
    }
}
