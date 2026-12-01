package thor.bridge_tournament.core.domain.settings;

import thor.bridge_tournament.core.exception.DomainValidationException;

import java.math.BigDecimal;
import java.util.Objects;

public record PercentageSetting(SettingKey key, String title, Double defaultValue,
                                double minFraction, double maxFractionExclusive) implements UserSetting<Double> {
    public PercentageSetting {
        Objects.requireNonNull(key);
        Objects.requireNonNull(title);
        if (!isValid(defaultValue, minFraction, maxFractionExclusive)) {
            throw new IllegalArgumentException("Default percentage is outside the setting's range");
        }
    }

    @Override
    public Class<Double> valueType() {
        return Double.class;
    }

    @Override
    public Double parseInput(String input) {
        if (input == null) throw new DomainValidationException(inputHint());
        String percentage = input.strip();
        if (percentage.endsWith("%")) {
            percentage = percentage.substring(0, percentage.length() - 1).strip();
        }
        try {
            BigDecimal fraction = new BigDecimal(percentage.replace(',', '.')).movePointLeft(2);
            if (fraction.compareTo(BigDecimal.valueOf(minFraction)) < 0) {
                throw new DomainValidationException(inputHint());
            }
            double value = fraction.doubleValue();
            validate(value);
            return value;
        } catch (NumberFormatException | ArithmeticException e) {
            throw new DomainValidationException(inputHint());
        }
    }

    @Override
    public void validate(Double value) {
        if (!isValid(value, minFraction, maxFractionExclusive)) throw new DomainValidationException(inputHint());
    }

    public String inputHint() {
        return "Введите число от " + format(minFraction) + " до " + format(maxFractionExclusive)
                + " (не включая верхнюю границу).";
    }

    public static String format(double fraction) {
        return BigDecimal.valueOf(fraction).movePointRight(2).stripTrailingZeros().toPlainString().replace('.', ',') + "%";
    }

    private static boolean isValid(Double value, double min, double maxExclusive) {
        return value != null && Double.isFinite(value) && value >= min && value < maxExclusive;
    }
}
