package thor.bridge_tournament.localapi;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import thor.bridge_tournament.core.port.input.SettingsEditor;
import thor.bridge_tournament.core.port.input.TournamentSettingsService;
import thor.bridge_tournament.localapi.ApiModels.Setting;
import thor.bridge_tournament.localapi.ApiModels.SettingValue;
import thor.bridge_tournament.localapi.security.ActorId;

import java.util.List;
import java.util.UUID;

import static thor.bridge_tournament.localapi.ApiPaths.*;

@RestController
@RequestMapping(DIRECTOR_TOURNAMENT + SETTINGS)
public class TournamentSettingsController {
    private final TournamentSettingsService settings;

    public TournamentSettingsController(TournamentSettingsService settings) {
        this.settings = settings;
    }

    @GetMapping
    public List<Setting> settings(@ActorId UUID actor) {
        SettingsEditor editor = settings.editSettings(actor);
        return editor.settings().stream().map(definition -> Setting.from(editor.getSetting(definition.key().name()))).toList();
    }

    @GetMapping(SETTING_KEY)
    public Setting setting(@ActorId UUID actor, @PathVariable String key) {
        return Setting.from(settings.editSettings(actor).getSetting(key));
    }

    @PutMapping(SETTING_KEY)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void update(@ActorId UUID actor, @PathVariable String key, @RequestBody @Valid SettingValue input) {
        settings.editSettings(actor).setSetting(key, input.value());
    }
}
