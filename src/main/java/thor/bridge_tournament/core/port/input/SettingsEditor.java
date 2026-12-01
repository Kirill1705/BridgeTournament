package thor.bridge_tournament.core.port.input;

import thor.bridge_tournament.core.domain.settings.UserSetting;
import thor.bridge_tournament.core.port.dto.UserSettingDto;

import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Function;

public record SettingsEditor(List<UserSetting<?>> settings, Function<String, UserSettingDto<?>> load,
                             BiConsumer<String, String> save) {
    public UserSettingDto<?> getSetting(String key) {
        return load.apply(key);
    }

    public void setSetting(String key, String value) {
        save.accept(key, value);
    }
}
