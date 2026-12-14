package thor.bridge_tournament.core.port.input;

import thor.bridge_tournament.core.domain.settings.UserSetting;
import thor.bridge_tournament.core.port.dto.UserSettingDto;
import thor.bridge_tournament.core.service.access.InputPortLog;
import thor.bridge_tournament.core.service.access.InputPortLog.Argument;

import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Function;

public record SettingsEditor(List<UserSetting<?>> settings, Function<String, UserSettingDto<?>> load,
                             BiConsumer<String, String> save) {
    public UserSettingDto<?> getSetting(String key) {
        return InputPortLog.call("SettingsEditor", "getSetting", List.of(new Argument("key", key)), () -> load.apply(key));
    }

    public void setSetting(String key, String value) {
        InputPortLog.call("SettingsEditor", "setSetting", List.of(new Argument("key", key), new Argument("value", value)), () -> {
            save.accept(key, value);
            return null;
        });
    }
}
