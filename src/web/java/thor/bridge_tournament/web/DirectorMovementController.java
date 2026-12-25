package thor.bridge_tournament.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import thor.bridge_tournament.core.domain.movement.MovementValidator;
import thor.bridge_tournament.core.port.dto.movement.MovementDto;
import thor.bridge_tournament.core.port.dto.movement.MovementTemplateDto;
import thor.bridge_tournament.core.port.dto.movement.MovementTemplateSummaryDto;
import thor.bridge_tournament.core.port.input.MovementService;
import thor.bridge_tournament.core.port.input.TournamentScheduleService;
import thor.bridge_tournament.localapi.ApiErrors;
import thor.bridge_tournament.localapi.security.ActorId;
import thor.bridge_tournament.presentation.html.HtmlMovementCreator;
import thor.bridge_tournament.presentation.telegram.MovementTemplateFile;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/director/desk")
public class DirectorMovementController {
    private static final Logger LOG = LoggerFactory.getLogger(DirectorMovementController.class);
    private static final String TEMPLATES = "/templates";
    private final MovementService movements;
    private final TournamentScheduleService schedules;
    private final HtmlMovementCreator html;

    public DirectorMovementController(MovementService movements, TournamentScheduleService schedules, HtmlMovementCreator html) {
        this.movements = movements;
        this.schedules = schedules;
        this.html = html;
    }

    @GetMapping("/movement.html")
    public ResponseEntity<byte[]> movement(@ActorId UUID actor) {
        return document(html.create(schedules.schedule(actor)));
    }

    @GetMapping(TEMPLATES)
    public List<MovementTemplateSummaryDto> templates(@ActorId UUID actor) {
        return movements.getPersonalTemplates(actor);
    }

    @PostMapping(TEMPLATES)
    @ResponseStatus(HttpStatus.CREATED)
    public void add(@ActorId UUID actor, @RequestBody @Valid TemplateInput input) {
        input.save(movements, actor);
    }

    @GetMapping(TEMPLATES + "/{id}/html")
    public ResponseEntity<byte[]> preview(@ActorId UUID actor, @PathVariable UUID id) {
        return document(html.createTemplate(movements.getPersonalTemplate(actor, id)));
    }

    @GetMapping(TEMPLATES + "/{id}/json")
    public ResponseEntity<byte[]> export(@ActorId UUID actor, @PathVariable UUID id) {
        return jsonFile(movements.getPersonalTemplate(actor, id));
    }

    public static ResponseEntity<byte[]> jsonFile(MovementTemplateDto template) {
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=movement.json")
                .header(HttpHeaders.CONTENT_TYPE, "application/json")
                .body(MovementTemplateFile.write(template));
    }

    public static ResponseEntity<byte[]> document(String contents) {
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=movement.html")
                .header(HttpHeaders.CONTENT_TYPE, "text/html;charset=UTF-8").body(contents.getBytes(StandardCharsets.UTF_8));
    }

    public record TemplateInput(@NotBlank String json, boolean confirmed) {
        public void save(MovementService movements, UUID actor) {
            MovementTemplateFile template = MovementTemplateFile.read(json);
            MovementDto movement = template.movement();
            if (new MovementValidator().repeatsOpponents(movement.body())) {
                ApiErrors.requireConfirmation("repeated-opponents", "В этом шаблоне некоторые пары встретятся повторно.",
                        true, confirmed);
            }
            movements.addMovementTemplate(actor, template.description(), movement);
            LOG.info("web_personal_template_created actor_id={} type={} pairs={} rounds={} meetings={} confirmed={}",
                    actor, movement.type(), movement.pairsCount(), movement.roundsCount(), movement.body().size(), confirmed);
        }
    }
}
