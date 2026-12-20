package thor.bridge_tournament.localapi;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import thor.bridge_tournament.core.domain.player.ProfileField;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.movement.MovementTemplateDto;
import thor.bridge_tournament.core.port.dto.movement.MovementTemplateSummaryDto;
import thor.bridge_tournament.core.port.input.MovementService;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.core.port.input.UserSettingsService;
import thor.bridge_tournament.localapi.ApiModels.MovementInput;
import thor.bridge_tournament.localapi.ApiModels.Setting;
import thor.bridge_tournament.localapi.ApiModels.SettingValue;
import thor.bridge_tournament.localapi.security.ActorId;

import java.util.List;
import java.util.UUID;

import static thor.bridge_tournament.localapi.ApiPaths.*;

@RestController
@RequestMapping(ME)
public class AccountController {
    private final UserSettingsService settings;
    private final UserIdentityService identities;
    private final MovementService movements;

    public AccountController(UserSettingsService settings, UserIdentityService identities, MovementService movements) {
        this.settings = settings;
        this.identities = identities;
        this.movements = movements;
    }

    @GetMapping
    public Account current(@ActorId UUID actor) {
        return new Account(actor);
    }

    @GetMapping("/csrf")
    public ResponseEntity<Csrf> csrf(CsrfToken token) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Csrf(token.getHeaderName(), token.getToken()));
    }

    @GetMapping(PROFILE)
    public UserDto profile(@ActorId UUID actor) {
        return identities.getOwnProfile(actor);
    }

    @PutMapping(PROFILE + "/{field}")
    public UserDto updateProfile(@ActorId UUID actor, @PathVariable ProfileField field, @RequestBody @Valid ProfileValue input) {
        return identities.updateOwnProfile(actor, field, input.value());
    }

    @GetMapping(MOVEMENTS)
    public List<MovementTemplateSummaryDto> templates(@ActorId UUID actor) {
        return movements.getPersonalTemplates(actor);
    }

    @GetMapping(MOVEMENTS + "/{templateId}")
    public MovementTemplateDto template(@ActorId UUID actor, @PathVariable UUID templateId) {
        return movements.getPersonalTemplate(actor, templateId);
    }

    @PostMapping(MOVEMENTS)
    @ResponseStatus(HttpStatus.CREATED)
    public void addMovement(@ActorId UUID actor, @RequestBody @Valid MovementInput input) {
        movements.addMovementTemplate(actor, input.description(), input.toPort());
    }

    @GetMapping(SETTINGS)
    public List<Setting> settings(@ActorId UUID actor) {
        return settings.getSettings().stream().map(definition -> Setting.from(settings.getSetting(actor, definition.key().name()))).toList();
    }

    @GetMapping(SETTINGS + SETTING_KEY)
    public Setting setting(@ActorId UUID actor, @PathVariable String key) {
        return Setting.from(settings.getSetting(actor, key));
    }

    @PutMapping(SETTINGS + SETTING_KEY)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void updateSetting(@ActorId UUID actor, @PathVariable String key, @RequestBody @Valid SettingValue input) {
        settings.setSetting(actor, key, input.value());
    }

    public record Account(UUID userId) {}

    public record ProfileValue(@NotBlank String value) {}

    public record Csrf(String headerName, String token) {}
}
