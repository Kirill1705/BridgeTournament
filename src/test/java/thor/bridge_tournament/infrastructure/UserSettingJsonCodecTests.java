package thor.bridge_tournament.infrastructure;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import thor.bridge_tournament.core.domain.settings.*;
import thor.bridge_tournament.infrastructure.mapping.UserSettingJsonCodec;

import static org.junit.jupiter.api.Assertions.*;

public class UserSettingJsonCodecTests {
    private enum Mode { ALL, NONE }
    private final UserSettingJsonCodec codec = new UserSettingJsonCodec();
    private final BooleanUserSetting flag = new BooleanUserSetting(SettingKey.REQUEST_RESULT_CONFIRMATION, "Флаг", true);
    private final EnumUserSetting<Mode> mode = new EnumUserSetting<>(SettingKey.NOTIFY_OWN_BOARD_RESULTS, "Режим", Mode.class, Mode.ALL);

    @ParameterizedTest
    @ValueSource(strings = {"\"true\"", "1", "null", "[]", "{}", "true false", "invalid"})
    public void corruptBooleanStorageIsNotCoercedOrSilentlyReplacedByDefault(String json) {
        assertThrows(IllegalStateException.class, () -> codec.decode(flag, json));
    }

    @ParameterizedTest
    @ValueSource(strings = {"true", "1", "null", "\"UNKNOWN\"", "[]", "{}"})
    public void enumStorageRequiresAStringContainingAKnownConstant(String json) {
        assertThrows(IllegalStateException.class, () -> codec.decode(mode, json));
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"0.1\"", "true", "null", "0.5", "-0.01", "1e1000"})
    public void percentageStorageRequiresANumericFractionWithinItsRange(String json) {
        assertThrows(IllegalStateException.class, () -> codec.decode(TournamentSettings.IMP_TRIM, json));
    }
}
