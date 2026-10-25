package thor.bridge_tournament.core.domain.player;

import lombok.Setter;
import thor.bridge_tournament.core.exception.DomainValidationException;

import java.util.UUID;
import java.util.regex.Pattern;

public final class User {
    private static final Pattern SINGLE_WORD = Pattern.compile("[^\\s\\p{Z}\\x1c-\\x1f]+", Pattern.UNICODE_CHARACTER_CLASS);

    @Setter
    private UUID uuid;
    private final String name;
    private final String surname;
    private final SportCategory category;
    private final String username;

    public User(UUID uuid, String name, String surname, SportCategory category, String username) {
        this.uuid = uuid;
        this.name = requireSingleWordName(name);
        this.surname = requireSingleWordName(surname);
        this.category = category;
        this.username = username;
    }

    public UUID uuid() {
        return uuid;
    }

    public static String requireSingleWordName(String value) {
        String normalized = value == null ? "" : value.strip();
        if (!SINGLE_WORD.matcher(normalized).matches() || normalized.codePoints().noneMatch(Character::isLetter)) {
            throw new DomainValidationException("Имя и фамилия должны быть указаны каждое одним словом, без пробелов. Например: Иван, Иванов.");
        }
        return normalized;
    }

    public String name() {
        return name;
    }

    public String surname() {
        return surname;
    }

    public SportCategory category() {
        return category;
    }

    public String username() {
        return username;
    }
}
