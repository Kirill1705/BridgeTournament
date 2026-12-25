package thor.bridge_tournament.core.domain.settings;

import thor.bridge_tournament.core.exception.DomainValidationException;

import java.util.Locale;

public enum SettingKey {
    REQUEST_RESULT_CONFIRMATION,
    NOTIFY_OWN_BOARD_RESULTS,
    NOTIFY_TOURNAMENT_STATUS,
    SHOW_OWN_PAIR_POINTS,
    SHOW_OPENING_LEADS,
    ASK_BOARD_LOOKUP_MODE,
    CONFIRM_MCP_CHANGES,
    IMP_TRIM_FRACTION,
    TEAMS_ENABLED;

    public static SettingKey fromString(String key) {
        if (key != null) {
            try {
                return valueOf(key.strip().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ignored) {
            }
        }
        throw new DomainValidationException("Неизвестная настройка: " + key);
    }
}
