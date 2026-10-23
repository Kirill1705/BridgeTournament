package thor.bridge_tournament.infrastructure.repository;

import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import thor.bridge_tournament.core.domain.settings.UserSetting;
import thor.bridge_tournament.core.port.output.repository.UserSettingsRepository;
import thor.bridge_tournament.infrastructure.mapping.UserSettingJsonCodec;

import java.util.Optional;
import java.util.UUID;
import java.util.Collection;
import java.util.Map;
import java.util.HashMap;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

@Repository
@RequiredArgsConstructor
public class UserSettingsRepositoryImpl implements UserSettingsRepository {
    private final JdbcTemplate jdbc;
    private final EntityManager entityManager;
    private final UserSettingJsonCodec codec = new UserSettingJsonCodec();

    @Override
    public <T> Map<UUID, T> findForUsers(Collection<UUID> userIds, UserSetting<T> setting) {
        if (userIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, T> values = new HashMap<>();
        new NamedParameterJdbcTemplate(jdbc).query(
                "SELECT user_id, value::text FROM user_settings WHERE user_id IN (:users) AND setting_key = :key",
                Map.of("users", userIds, "key", setting.key().name()), rs -> {
                    values.put(rs.getObject(1, UUID.class), codec.decode(setting, rs.getString(2)));
                });
        return values;
    }

    @Override
    public <T> Optional<T> find(UUID userId, UserSetting<T> setting) {
        return jdbc.query("SELECT value::text FROM user_settings WHERE user_id = ? AND setting_key = ?",
                (rs, row) -> codec.decode(setting, rs.getString(1)), userId, setting.key().name()).stream().findFirst();
    }

    @Override
    @Transactional
    public <T> void save(UUID userId, UserSetting<T> setting, T value) {
        String json = codec.encode(setting, value);
        entityManager.flush();
        jdbc.update("""
                INSERT INTO user_settings (user_id, setting_key, value) VALUES (?, ?, CAST(? AS jsonb))
                ON CONFLICT (user_id, setting_key) DO UPDATE SET value = EXCLUDED.value
                WHERE user_settings.value IS DISTINCT FROM EXCLUDED.value
                """, userId, setting.key().name(), json);
    }
}
