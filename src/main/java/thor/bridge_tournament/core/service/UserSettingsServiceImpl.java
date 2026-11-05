package thor.bridge_tournament.core.service;

import lombok.RequiredArgsConstructor;
import thor.bridge_tournament.core.domain.settings.SettingKey;
import thor.bridge_tournament.core.domain.settings.UserSetting;
import thor.bridge_tournament.core.domain.settings.UserSettingsRegistry;
import thor.bridge_tournament.core.port.dto.UserSettingDto;
import thor.bridge_tournament.core.port.input.UserSettingsService;
import thor.bridge_tournament.core.port.output.repository.UserRepository;
import thor.bridge_tournament.core.port.output.repository.UserSettingsRepository;

import java.util.List;
import java.util.UUID;

@RequiredArgsConstructor
public class UserSettingsServiceImpl implements UserSettingsService {
    private final UserSettingsRegistry registry;
    private final UserSettingsRepository repository;
    private final UserRepository users;

    @Override
    public List<UserSetting<?>> getSettings() {
        return registry.getSettings();
    }

    @Override
    public UserSettingDto<?> getSetting(UUID userId, String settingKey) {
        UserSetting<?> setting = registry.get(SettingKey.fromString(settingKey));
        users.getById(userId);
        return getValue(userId, setting);
    }

    @Override
    public void setSetting(UUID userId, String settingKey, String value) {
        UserSetting<?> setting = registry.get(SettingKey.fromString(settingKey));
        users.getById(userId);
        saveValue(userId, setting, value);
    }

    private <T> UserSettingDto<T> getValue(UUID userId, UserSetting<T> setting) {
        return new UserSettingDto<>(setting, repository.find(userId, setting).orElseGet(setting::defaultValue));
    }

    private <T> void saveValue(UUID userId, UserSetting<T> setting, String input) {
        T value = setting.parseInput(input);
        setting.validate(value);
        repository.save(userId, setting, value);
    }
}
