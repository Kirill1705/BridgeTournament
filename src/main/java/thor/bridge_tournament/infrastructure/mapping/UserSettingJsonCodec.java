package thor.bridge_tournament.infrastructure.mapping;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import thor.bridge_tournament.core.domain.settings.BooleanUserSetting;
import thor.bridge_tournament.core.domain.settings.EnumUserSetting;
import thor.bridge_tournament.core.domain.settings.PercentageSetting;
import thor.bridge_tournament.core.domain.settings.UserSetting;
import thor.bridge_tournament.core.exception.DomainValidationException;

public class UserSettingJsonCodec {
    private final ObjectMapper mapper = new ObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    public <T> String encode(UserSetting<T> setting, T value) {
        setting.validate(value);
        try {
            return mapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot encode setting " + setting.key(), e);
        }
    }

    public <T> T decode(UserSetting<T> setting, String json) {
        try {
            JsonNode node = mapper.readTree(json);
            T value;
            if (setting instanceof BooleanUserSetting && node != null && node.isBoolean()) {
                value = setting.valueType().cast(node.booleanValue());
            } else if (setting instanceof EnumUserSetting<?> && node != null && node.isTextual()) {
                value = setting.parseInput(node.textValue());
            } else if (setting instanceof PercentageSetting && node != null && node.isNumber()) {
                value = setting.valueType().cast(node.doubleValue());
            } else {
                throw new IllegalStateException("Invalid stored JSON type for setting " + setting.key());
            }
            setting.validate(value);
            return value;
        } catch (JsonProcessingException | DomainValidationException e) {
            throw new IllegalStateException("Invalid stored value for setting " + setting.key(), e);
        }
    }
}
