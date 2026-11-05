package thor.infrastructure;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.input.UserService;

import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

@InfrastructureTest
public class UserNameConstraintsTests {
    @Autowired private UserService users;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private EntityManager entityManager;

    @ParameterizedTest
    @MethodSource("invalidNames")
    public void databaseRejectsInvalidNamesEvenWhenApplicationValidationIsBypassed(String column, String value) {
        UUID id = users.register(new UserDto(null, null, "Иван", "Иванов", 5d));
        entityManager.flush();

        DataIntegrityViolationException error = assertThrows(DataIntegrityViolationException.class,
                () -> jdbc.update("UPDATE users SET " + column + " = ? WHERE id = ?", value, id));
        SQLException cause = assertInstanceOf(SQLException.class, error.getMostSpecificCause());
        assertEquals(value == null ? "23502" : "23514", cause.getSQLState());
        if (value != null) {
            assertTrue(cause.getMessage().contains("ck_users_" + column + "_single_word"));
        }
    }

    public static Stream<Arguments> invalidNames() {
        return List.of("name", "surname").stream().flatMap(column -> Stream.of(
                null, "", " ", ".", "123", "Иван Иванов", "Иван\tИванов", "Иван\nИванов",
                "Иван\u00a0Иванов", "Иван\u2007Иванов", "Иван\u202fИванов", "Иван\u2003Иванов")
                .map(value -> Arguments.of(column, value)));
    }
}
