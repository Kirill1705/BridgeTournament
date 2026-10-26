package thor.bridge_tournament.core.port.input;

import thor.bridge_tournament.core.domain.settings.UserSetting;
import thor.bridge_tournament.core.port.dto.UserSettingDto;

import java.util.List;
import java.util.UUID;

public interface UserSettingsService {
    List<UserSetting<?>> getSettings();

    /** Returns the saved value or the setting's non-null default. */
    UserSettingDto<?> getSetting(UUID userId, String settingKey);

    /** Repeating the same value is allowed. */
    void setSetting(UUID userId, String settingKey, String value);
}
