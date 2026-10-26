package thor.bridge_tournament.core.domain.settings;

import thor.bridge_tournament.core.exception.DomainValidationException;

import java.util.Objects;

public record BooleanUserSetting(SettingKey key, String title, Boolean defaultValue) implements UserSetting<Boolean> {
    public BooleanUserSetting {
        Objects.requireNonNull(key);
        Objects.requireNonNull(title);
        Objects.requireNonNull(defaultValue);
    }

    @Override
    public Class<Boolean> valueType() {
        return Boolean.class;
    }

    @Override
    public Boolean parseInput(String input) {
        if (input != null) {
            if (input.strip().equalsIgnoreCase("true")) {
                return true;
            }
            if (input.strip().equalsIgnoreCase("false")) {
                return false;
            }
        }
        throw new DomainValidationException("Для настройки «" + title + "» требуется true или false");
    }

    @Override
    public void validate(Boolean value) {
        if (value == null) {
            throw new DomainValidationException("Значение настройки «" + title + "» не может быть пустым");
        }
    }
}
