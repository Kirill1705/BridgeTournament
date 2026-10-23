package thor.bridge_tournament.presentation.telegram.session.state.settings;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.Setter;
import thor.bridge_tournament.core.domain.settings.UserSetting;
import thor.bridge_tournament.core.port.dto.UserSettingDto;

import java.util.List;

@Getter
@RequiredArgsConstructor
public class SettingsData {
    private final List<UserSetting<?>> settings;
    @Setter
    private UserSettingDto<?> selected;
    @Setter
    private String value;
    @Setter
    private boolean unchanged;

    public boolean isComplete() {
        return unchanged || value != null;
    }
}
