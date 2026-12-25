package thor.infrastructure;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import thor.bridge_tournament.core.domain.settings.*;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.input.UserService;
import thor.bridge_tournament.core.port.input.UserSettingsService;
import thor.bridge_tournament.core.port.output.repository.UserSettingsRepository;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@InfrastructureTest
public class UserSettingsTests {
    private enum Mode { ALL, NONE }

    @Autowired private UserSettingsService settings;
    @Autowired private UserSettingsRepository repository;
    @Autowired private UserService users;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private EntityManager entityManager;

    @Test
    public void migratedStorageKeepsDefaultsWithoutRowsAndIsolatesUsersAndKeys() {
        UUID first = user();
        UUID second = user();
        String confirmation = SettingKey.REQUEST_RESULT_CONFIRMATION.name();
        String notification = SettingKey.NOTIFY_OWN_BOARD_RESULTS.name();
        String ownPairPoints = SettingKey.SHOW_OWN_PAIR_POINTS.name();
        String lookupMode = SettingKey.ASK_BOARD_LOOKUP_MODE.name();
        String mcpConfirmation = SettingKey.CONFIRM_MCP_CHANGES.name();
        assertEquals(List.of(SettingKey.REQUEST_RESULT_CONFIRMATION, SettingKey.NOTIFY_OWN_BOARD_RESULTS,
                        SettingKey.NOTIFY_TOURNAMENT_STATUS, SettingKey.SHOW_OWN_PAIR_POINTS,
                        SettingKey.SHOW_OPENING_LEADS, SettingKey.ASK_BOARD_LOOKUP_MODE, SettingKey.CONFIRM_MCP_CHANGES),
                settings.getSettings().stream().map(UserSetting::key).toList());
        assertEquals(false, settings.getSetting(first, confirmation).value());
        assertEquals(false, settings.getSetting(first, notification).value());
        assertEquals(true, settings.getSetting(first, SettingKey.NOTIFY_TOURNAMENT_STATUS.name()).value());
        assertEquals(false, settings.getSetting(first, ownPairPoints).value());
        assertEquals(false, settings.getSetting(first, SettingKey.SHOW_OPENING_LEADS.name()).value());
        assertEquals(false, settings.getSetting(first, lookupMode).value());
        assertEquals(false, settings.getSetting(first, mcpConfirmation).value());
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM user_settings", Integer.class));

        settings.setSetting(first, confirmation, "true");
        assertDoesNotThrow(() -> settings.setSetting(first, confirmation, "true"));
        settings.setSetting(first, notification, "true");
        entityManager.clear();
        assertEquals(true, settings.getSetting(first, confirmation).value());
        assertEquals(true, settings.getSetting(first, notification).value());
        assertEquals(false, settings.getSetting(second, confirmation).value());
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM user_settings WHERE user_id = ?", Integer.class, first));
        assertEquals("boolean", jdbc.queryForObject("SELECT jsonb_typeof(value) FROM user_settings WHERE user_id = ? AND setting_key = ?",
                String.class, first, confirmation));
        settings.setSetting(first, confirmation, "false");
        assertEquals(false, settings.getSetting(first, confirmation).value());
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM user_settings WHERE user_id = ?", Integer.class, first));
        settings.setSetting(first, SettingKey.NOTIFY_TOURNAMENT_STATUS.name(), "false");
        assertEquals(false, settings.getSetting(first, SettingKey.NOTIFY_TOURNAMENT_STATUS.name()).value());
        assertEquals(true, settings.getSetting(second, SettingKey.NOTIFY_TOURNAMENT_STATUS.name()).value());
        settings.setSetting(first, ownPairPoints, "true");
        entityManager.clear();
        assertEquals(true, settings.getSetting(first, ownPairPoints).value());
        assertEquals(false, settings.getSetting(second, ownPairPoints).value());
        settings.setSetting(first, ownPairPoints, "false");
        assertEquals(false, settings.getSetting(first, ownPairPoints).value());
        settings.setSetting(first, lookupMode, "true");
        entityManager.clear();
        assertEquals(true, settings.getSetting(first, lookupMode).value());
        assertEquals(false, settings.getSetting(second, lookupMode).value());
        settings.setSetting(first, mcpConfirmation, "true");
        entityManager.clear();
        assertEquals(true, settings.getSetting(first, mcpConfirmation).value());
        assertEquals(false, settings.getSetting(second, mcpConfirmation).value());
    }

    @Test
    public void enumRoundTripsThroughJsonbAsStringAndCorruptBooleanIsRejected() {
        UUID user = user();
        var mode = new EnumUserSetting<>(SettingKey.NOTIFY_OWN_BOARD_RESULTS, "Режим", Mode.class, Mode.ALL);
        repository.save(user, mode, Mode.NONE);
        assertEquals(Mode.NONE, repository.find(user, mode).orElseThrow());
        assertEquals("string", jdbc.queryForObject("SELECT jsonb_typeof(value) FROM user_settings WHERE user_id = ?",
                String.class, user));
        var flag = new BooleanUserSetting(SettingKey.REQUEST_RESULT_CONFIRMATION, "Подтверждение", true);
        jdbc.update("INSERT INTO user_settings(user_id, setting_key, value) VALUES (?, ?, CAST(? AS jsonb))",
                user, flag.key().name(), "\"true\"");
        assertThrows(IllegalStateException.class, () -> settings.getSetting(user, flag.key().name()));
    }

    private UUID user() {
        return users.register(new UserDto(null, "settings_" + UUID.randomUUID(), "Анна", "Иванова", 5d));
    }
}
