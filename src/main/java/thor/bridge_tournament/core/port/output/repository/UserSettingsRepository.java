package thor.bridge_tournament.core.port.output.repository;

import thor.bridge_tournament.core.domain.settings.UserSetting;

import java.util.Optional;
import java.util.UUID;

public interface UserSettingsRepository {
    <T> Optional<T> find(UUID userId, UserSetting<T> setting);

    <T> void save(UUID userId, UserSetting<T> setting, T value);
}
