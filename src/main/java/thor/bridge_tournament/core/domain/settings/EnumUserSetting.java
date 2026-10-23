package thor.bridge_tournament.core.domain.settings;

import thor.bridge_tournament.core.exception.DomainValidationException;

import java.util.List;
import java.util.Objects;

public record EnumUserSetting<E extends Enum<E>>(SettingKey key, String title, Class<E> valueType, E defaultValue)
        implements UserSetting<E> {
    public EnumUserSetting {
        Objects.requireNonNull(key);
        Objects.requireNonNull(title);
        Objects.requireNonNull(valueType);
        if (!valueType.isEnum() || !valueType.isInstance(defaultValue)) {
            throw new IllegalArgumentException("The default must belong to the setting's enum");
        }
    }

    public List<E> options() {
        return List.of(valueType.getEnumConstants());
    }

    @Override
    public E parseInput(String input) {
        if (input != null) {
            try {
                return Enum.valueOf(valueType, input.strip());
            } catch (IllegalArgumentException ignored) {
            }
        }
        throw new DomainValidationException("Недопустимое значение настройки «" + title + "»");
    }

    @Override
    public void validate(E value) {
        if (!valueType.isInstance(value)) {
            throw new DomainValidationException("Недопустимое значение настройки «" + title + "»");
        }
    }
}
