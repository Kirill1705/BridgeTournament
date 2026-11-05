package thor.bridge_tournament.core.domain.settings;

import thor.bridge_tournament.core.exception.DomainValidationException;

import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

public class UserSettingsRegistry {
    private final Map<SettingKey, UserSetting<?>> settings;

    public UserSettingsRegistry(Collection<? extends UserSetting<?>> definitions) {
        var registered = new EnumMap<SettingKey, UserSetting<?>>(SettingKey.class);
        for (UserSetting<?> definition : definitions) {
            if (registered.putIfAbsent(definition.key(), definition) != null) {
                throw new IllegalArgumentException("Duplicate setting: " + definition.key());
            }
        }
        settings = Collections.unmodifiableMap(registered);
    }

    public List<UserSetting<?>> getSettings() {
        return List.copyOf(settings.values());
    }

    public UserSetting<?> get(SettingKey key) {
        UserSetting<?> setting = settings.get(key);
        if (setting == null) {
            throw new DomainValidationException("Неизвестная настройка: " + key);
        }
        return setting;
    }
}
