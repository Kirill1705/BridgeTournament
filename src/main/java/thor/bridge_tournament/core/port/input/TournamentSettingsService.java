package thor.bridge_tournament.core.port.input;

import thor.bridge_tournament.core.port.dto.UserSettingDto;

import java.util.List;
import java.util.UUID;

public interface TournamentSettingsService {
    SettingsEditor editSettings(UUID directorId);

    List<UserSettingDto<?>> readSettings(UUID userId, UUID tournamentId);
}
