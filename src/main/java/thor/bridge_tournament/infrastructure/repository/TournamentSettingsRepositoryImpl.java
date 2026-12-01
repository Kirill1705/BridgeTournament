package thor.bridge_tournament.infrastructure.repository;

import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import thor.bridge_tournament.core.domain.settings.UserSetting;
import thor.bridge_tournament.core.port.output.repository.TournamentSettingsRepository;
import thor.bridge_tournament.infrastructure.mapping.UserSettingJsonCodec;

import java.util.Optional;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class TournamentSettingsRepositoryImpl implements TournamentSettingsRepository {
    private final JdbcTemplate jdbc;
    private final EntityManager entityManager;
    private final UserSettingJsonCodec codec = new UserSettingJsonCodec();

    @Override
    public <T> Optional<T> find(UUID tournamentId, UserSetting<T> setting) {
        return jdbc.query("SELECT value::text FROM tournament_settings WHERE tournament_id = ? AND setting_key = ?",
                (rs, row) -> codec.decode(setting, rs.getString(1)), tournamentId, setting.key().name()).stream().findFirst();
    }

    @Override
    @Transactional
    public <T> void save(UUID tournamentId, UserSetting<T> setting, T value) {
        String json = codec.encode(setting, value);
        entityManager.flush();
        jdbc.update("""
                INSERT INTO tournament_settings (tournament_id, setting_key, value) VALUES (?, ?, CAST(? AS jsonb))
                ON CONFLICT (tournament_id, setting_key) DO UPDATE SET value = EXCLUDED.value
                WHERE tournament_settings.value IS DISTINCT FROM EXCLUDED.value
                """, tournamentId, setting.key().name(), json);
    }
}
