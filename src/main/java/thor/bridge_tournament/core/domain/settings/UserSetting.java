package thor.bridge_tournament.core.domain.settings;

public sealed interface UserSetting<T> permits BooleanUserSetting, EnumUserSetting, PercentageSetting {
    SettingKey key();

    String title();

    Class<T> valueType();

    T defaultValue();

    T parseInput(String input);

    void validate(T value);
}
