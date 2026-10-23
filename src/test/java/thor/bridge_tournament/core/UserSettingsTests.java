package thor.bridge_tournament.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import thor.bridge_tournament.core.domain.settings.*;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.port.output.repository.UserRepository;
import thor.bridge_tournament.core.port.output.repository.UserSettingsRepository;
import thor.bridge_tournament.core.service.UserSettingsServiceImpl;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class UserSettingsTests {
    private enum Mode { ALL, ONLY_OTHER_PLAYERS, NONE }

    private final BooleanUserSetting confirmation = new BooleanUserSetting(
            SettingKey.REQUEST_RESULT_CONFIRMATION, "Подтверждение", true);
    private final BooleanUserSetting notification = new BooleanUserSetting(
            SettingKey.NOTIFY_OWN_BOARD_RESULTS, "Уведомления", false);
    private final UserSettingsRegistry registry = new UserSettingsRegistry(List.of(confirmation, notification));
    private final MemoryRepository repository = new MemoryRepository();
    private final UserRepository users = mock(UserRepository.class);
    private final UserSettingsServiceImpl service = new UserSettingsServiceImpl(registry, repository, users);

    @Test
    void catalogIsCompleteImmutableAndDoesNotReadUsersOrValues() {
        assertEquals(List.of(confirmation, notification), service.getSettings());
        assertThrows(UnsupportedOperationException.class, () -> service.getSettings().clear());
        verifyNoInteractions(users);
        assertTrue(repository.values.isEmpty());
    }

    @Test
    void missingValuesReturnActualDefaultsWithoutWritingDatabaseRows() {
        UUID user = UUID.randomUUID();
        assertEquals(true, service.getSetting(user, confirmation.key().name()).value());
        assertEquals(false, service.getSetting(user, notification.key().name()).value());
        assertSame(confirmation, service.getSetting(user, confirmation.key().name()).setting());
        assertTrue(repository.values.isEmpty());
    }

    @Test
    void storesFalseAndRepeatedAssignmentsAreIdempotentAndUserSpecific() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        service.setSetting(first, " request_result_confirmation ", " false ");
        assertDoesNotThrow(() -> service.setSetting(first, confirmation.key().name(), "FALSE"));
        assertEquals(false, service.getSetting(first, confirmation.key().name()).value());
        assertEquals(true, service.getSetting(second, confirmation.key().name()).value());
        assertEquals(1, repository.values.size());
        service.setSetting(first, confirmation.key().name(), "true");
        assertEquals(true, service.getSetting(first, confirmation.key().name()).value());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"yes", "Да", "1", "0", "null", "false true"})
    void invalidBooleanInputCannotOverwriteExistingValue(String input) {
        UUID user = UUID.randomUUID();
        service.setSetting(user, confirmation.key().name(), "true");
        assertThrows(DomainValidationException.class,
                () -> service.setSetting(user, confirmation.key().name(), input));
        assertEquals(true, service.getSetting(user, confirmation.key().name()).value());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"unknown", "notification_mode", "REQUEST_RESULT_CONFIRMATION; DROP TABLE users"})
    void unknownKeysFailBeforeRepositoryAccess(String key) {
        UUID user = UUID.randomUUID();
        assertThrows(DomainValidationException.class, () -> service.getSetting(user, key));
        assertThrows(DomainValidationException.class, () -> service.setSetting(user, key, "true"));
        verifyNoInteractions(users);
        assertTrue(repository.values.isEmpty());
    }

    @Test
    void enumSettingsUseTheirOwnTypeDefaultsAndAllowedValues() {
        var setting = new EnumUserSetting<>(SettingKey.NOTIFY_OWN_BOARD_RESULTS, "Режим", Mode.class, Mode.ALL);
        var enums = new UserSettingsServiceImpl(new UserSettingsRegistry(List.of(setting)), repository, users);
        UUID user = UUID.randomUUID();
        assertEquals(Mode.ALL, enums.getSetting(user, setting.key().name()).value());
        assertEquals(List.of(Mode.ALL, Mode.ONLY_OTHER_PLAYERS, Mode.NONE), setting.options());
        enums.setSetting(user, setting.key().name(), "NONE");
        assertEquals(Mode.NONE, enums.getSetting(user, setting.key().name()).value());
        assertDoesNotThrow(() -> enums.setSetting(user, setting.key().name(), "NONE"));
        assertThrows(DomainValidationException.class, () -> enums.setSetting(user, setting.key().name(), "true"));
        assertEquals(Mode.NONE, enums.getSetting(user, setting.key().name()).value());
    }

    @Test
    void duplicateKeysAreRejectedAndUnknownUsersCannotSaveValues() {
        assertThrows(IllegalArgumentException.class,
                () -> new UserSettingsRegistry(List.of(confirmation, confirmation)));
        UUID missing = UUID.randomUUID();
        when(users.getById(missing)).thenThrow(new java.util.NoSuchElementException());
        assertThrows(java.util.NoSuchElementException.class,
                () -> service.setSetting(missing, confirmation.key().name(), "false"));
        assertTrue(repository.values.isEmpty());
    }

    private static class MemoryRepository implements UserSettingsRepository {
        private record Key(UUID user, SettingKey setting) {}
        private final Map<Key, Object> values = new HashMap<>();

        @Override
        public <T> Optional<T> find(UUID userId, UserSetting<T> setting) {
            return Optional.ofNullable(values.get(new Key(userId, setting.key()))).map(setting.valueType()::cast);
        }

        @Override
        public <T> void save(UUID userId, UserSetting<T> setting, T value) {
            values.put(new Key(userId, setting.key()), value);
        }
    }
}
