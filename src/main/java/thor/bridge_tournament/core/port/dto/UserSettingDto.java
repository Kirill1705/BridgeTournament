package thor.bridge_tournament.core.port.dto;

import thor.bridge_tournament.core.domain.settings.UserSetting;

public record UserSettingDto<T>(UserSetting<T> setting, T value) {
    public UserSettingDto {
        setting.validate(value);
    }
}
