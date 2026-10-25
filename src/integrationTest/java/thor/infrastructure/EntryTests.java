package thor.infrastructure;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import thor.bridge_tournament.core.port.dto.board.PairBoardResult;
import thor.bridge_tournament.core.port.dto.board.RawBoardEntry;
import thor.bridge_tournament.core.port.input.BoardEntryService;
import thor.bridge_tournament.core.port.input.BoardService;
import thor.bridge_tournament.core.port.input.UserService;
import thor.bridge_tournament.core.port.dto.UserDto;

@InfrastructureTest
public class EntryTests {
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
        boardEntryService.addBoardEntryImps(userService.register(new UserDto(null, "user1", "Имя", "Фамилия", 5.0)), boardId, firstEntry, 0d);
        PairBoardResult result = boardEntryService.addBoardEntryImps(userService.register(new UserDto(null, "user2", "Имя", "Фамилия", 5.0)), boardId, secondEntry, 0d);
        Assertions.assertEquals(170, result.points());
        Assertions.assertEquals(-4, result.duplicatePoints());
    }
}
