package thor.bridge_tournament.core.port.output.repository;

import thor.bridge_tournament.core.domain.settings.UserSetting;

import java.util.Optional;
import java.util.UUID;
import java.util.Collection;
import java.util.Map;
import java.util.HashMap;

public interface UserSettingsRepository {
    <T> Optional<T> find(UUID userId, UserSetting<T> setting);

    <T> void save(UUID userId, UserSetting<T> setting, T value);

    default <T> Map<UUID, T> findForUsers(Collection<UUID> userIds, UserSetting<T> setting) {
        Map<UUID, T> values = new HashMap<>();
        for (UUID userId : userIds) {
            find(userId, setting).ifPresent(value -> values.put(userId, value));
        }
        return values;
    }
}
