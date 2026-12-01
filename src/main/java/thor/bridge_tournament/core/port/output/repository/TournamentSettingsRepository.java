package thor.bridge_tournament.core.port.output.repository;

import thor.bridge_tournament.core.domain.settings.UserSetting;

import java.util.Optional;
import java.util.UUID;

public interface TournamentSettingsRepository {
    <T> Optional<T> find(UUID tournamentId, UserSetting<T> setting);

    <T> void save(UUID tournamentId, UserSetting<T> setting, T value);
}
