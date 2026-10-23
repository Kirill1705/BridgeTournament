package thor.infrastructure;

import org.springframework.test.context.bean.override.mockito.MockitoBean;
import thor.bridge_tournament.core.port.output.BoardResultSender;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.testcontainers.junit.jupiter.Testcontainers;
import thor.bridge_tournament.core.port.dto.board.PairBoardResult;
import thor.bridge_tournament.core.port.dto.board.RawBoardEntry;
import thor.bridge_tournament.core.port.input.BoardEntryService;
import thor.bridge_tournament.core.port.input.BoardService;
import thor.bridge_tournament.core.port.input.UserService;
import thor.bridge_tournament.core.port.dto.UserDto;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ContextConfiguration(classes = thor.bridge_tournament.BridgeTournamentApplication.class)
@Testcontainers
@ActiveProfiles("test")
@ComponentScan(basePackages = {
        "thor.bridge_tournament.core.service",
        "thor.bridge_tournament.infrastructure"
})
public class EntryTests {
    @MockitoBean
    private BoardResultSender notificationSender;

    @Autowired
    private UserService userService;
    @Autowired
    private BoardEntryService boardEntryService;

    @Autowired
    private BoardService boardService;

    @Test
    public void addEntryTest_whenTwoEntriesAdd_ShouldCalculateResult() {
        int boardId = boardService.addBoard(1);
        RawBoardEntry firstEntry = new RawBoardEntry("4S", "N", "cK", 1);
        RawBoardEntry secondEntry = new RawBoardEntry("3S", "N", "cK", 1);
        boardEntryService.addBoardEntryImps(userService.register(new UserDto(null, "user1", null, null, 5.0)), boardId, firstEntry, 0d);
        PairBoardResult result = boardEntryService.addBoardEntryImps(userService.register(new UserDto(null, "user2", null, null, 5.0)), boardId, secondEntry, 0d);
        Assertions.assertEquals(170, result.points());
        Assertions.assertEquals(-4, result.duplicatePoints());
    }
}
