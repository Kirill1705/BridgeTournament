package thor.bridge_tournament.infrastructure;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import thor.bridge_tournament.core.domain.settings.*;
import thor.bridge_tournament.infrastructure.mapping.UserSettingJsonCodec;

import static org.junit.jupiter.api.Assertions.*;

class UserSettingJsonCodecTests {
    private enum Mode { ALL, NONE }
    private final UserSettingJsonCodec codec = new UserSettingJsonCodec();
    private final BooleanUserSetting flag = new BooleanUserSetting(SettingKey.REQUEST_RESULT_CONFIRMATION, "Флаг", true);
    private final EnumUserSetting<Mode> mode = new EnumUserSetting<>(SettingKey.NOTIFY_OWN_BOARD_RESULTS, "Режим", Mode.class, Mode.ALL);

    @Test
    void valuesRoundTripWithoutLosingTheirJavaAndJsonTypes() {
        assertEquals("false", codec.encode(flag, false));
        assertEquals(false, codec.decode(flag, "false"));
        assertEquals("\"NONE\"", codec.encode(mode, Mode.NONE));
        assertEquals(Mode.NONE, codec.decode(mode, "\"NONE\""));
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"true\"", "1", "null", "[]", "{}", "true false", "invalid"})
    void corruptBooleanStorageIsNotCoercedOrSilentlyReplacedByDefault(String json) {
        assertThrows(IllegalStateException.class, () -> codec.decode(flag, json));
    }

    @ParameterizedTest
    @ValueSource(strings = {"true", "1", "null", "\"UNKNOWN\"", "[]", "{}"})
    void enumStorageRequiresAStringContainingAKnownConstant(String json) {
        assertThrows(IllegalStateException.class, () -> codec.decode(mode, json));
    }
}
