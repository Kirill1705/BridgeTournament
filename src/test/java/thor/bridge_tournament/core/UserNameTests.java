package thor.bridge_tournament.core;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import thor.bridge_tournament.core.domain.player.SportCategory;
import thor.bridge_tournament.core.domain.player.User;
import thor.bridge_tournament.core.exception.DomainValidationException;

import static org.junit.jupiter.api.Assertions.*;

public class UserNameTests {
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", ".", "123", "Иван Иванов", "Иван\tИванов", "Иван\nИванов",
            "Иван\u00a0Иванов", "Иван\u2007Иванов", "Иван\u202fИванов", "Иван\u2003Иванов"})
    public void rejectsMissingAndMultiWordNamesInEitherField(String invalid) {
        DomainValidationException nameError = assertThrows(DomainValidationException.class,
                () -> new User(null, invalid, "Иванов", new SportCategory(5d), null));
        DomainValidationException surnameError = assertThrows(DomainValidationException.class,
                () -> new User(null, "Иван", invalid, new SportCategory(5d), null));
        assertTrue(nameError.getMessage().contains("одним словом"));
        assertEquals(nameError.getMessage(), surnameError.getMessage());
    }

    @ParameterizedTest
    @ValueSource(strings = {"Иван", "Анна-Мария", "O'Connor", "Élodie", "Игрок1"})
    public void acceptsSingleWordAndStripsAccidentalSurroundingWhitespace(String value) {
        var user = new User(null, " " + value + " ", "\t" + value + "\n", new SportCategory(5d), null);
        assertEquals(value, user.name());
        assertEquals(value, user.surname());
    }
}
