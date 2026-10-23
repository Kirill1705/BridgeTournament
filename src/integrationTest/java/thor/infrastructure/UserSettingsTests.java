package thor.infrastructure;

import org.springframework.test.context.bean.override.mockito.MockitoBean;
import thor.bridge_tournament.core.port.output.BoardResultSender;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.testcontainers.junit.jupiter.Testcontainers;
import thor.bridge_tournament.core.domain.settings.*;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.input.UserService;
import thor.bridge_tournament.core.port.input.UserSettingsService;
import thor.bridge_tournament.core.port.output.repository.UserSettingsRepository;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ContextConfiguration(classes = thor.bridge_tournament.BridgeTournamentApplication.class)
@Testcontainers
@ActiveProfiles("test")
@ComponentScan(basePackages = {"thor.bridge_tournament.core.service", "thor.bridge_tournament.infrastructure"})
class UserSettingsTests {
    @MockitoBean
    private BoardResultSender notificationSender;

    private enum Mode { ALL, NONE }

    @Autowired private UserSettingsService settings;
    @Autowired private UserSettingsRepository repository;
    @Autowired private UserService users;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private EntityManager entityManager;

    @Test
    void migratedStorageKeepsDefaultsWithoutRowsAndIsolatesUsersAndKeys() {
        UUID first = user();
        UUID second = user();
        var confirmation = SettingKey.REQUEST_RESULT_CONFIRMATION.name();
        var notification = SettingKey.NOTIFY_OWN_BOARD_RESULTS.name();
        assertEquals(List.of(SettingKey.REQUEST_RESULT_CONFIRMATION, SettingKey.NOTIFY_OWN_BOARD_RESULTS),
                settings.getSettings().stream().map(UserSetting::key).toList());
        assertEquals(false, settings.getSetting(first, confirmation).value());
        assertEquals(false, settings.getSetting(first, notification).value());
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
    }

    @Test
    void enumRoundTripsThroughJsonbAsStringAndCorruptBooleanIsRejected() {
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
