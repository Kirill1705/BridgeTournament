package thor.bridge_tournament.core.port.input;

import java.util.UUID;

public interface TournamentSettingsService {
    SettingsEditor editSettings(UUID directorId);
}
