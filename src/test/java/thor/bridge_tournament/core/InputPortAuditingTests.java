package thor.bridge_tournament.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import thor.bridge_tournament.core.domain.board.Direction;
import thor.bridge_tournament.core.exception.BoardEntryStateException;
import thor.bridge_tournament.core.port.dto.board.BoardHandResultDto;
import thor.bridge_tournament.core.port.input.BoardService;
import thor.bridge_tournament.core.service.access.InputPortLog;
import thor.bridge_tournament.core.service.access.InputPortLog.Argument;
import thor.bridge_tournament.core.service.access.OperationLogContext;
import thor.bridge_tournament.infrastructure.InputPortAuditing;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@ExtendWith(OutputCaptureExtension.class)
public class InputPortAuditingTests {
    @Test
    public void recordsNamedArgumentsReturnValueAndTypedFailureWithTheSameOperation(CapturedOutput output) {
        BoardService port = (BoardService) new InputPortAuditing().postProcessAfterInitialization(new TestBoardService(), "boardService");
        String operationId = UUID.randomUUID().toString();
        try (OperationLogContext.Scope scope = OperationLogContext.open(OperationLogContext.TELEGRAM, operationId)) {
            assertEquals(42, port.addBoard(8, "private-pbn-data"));
            BoardEntryStateException error = assertThrows(BoardEntryStateException.class, () -> port.addBoard(9));
            assertEquals(BoardEntryStateException.Reason.SCHEDULE_CONFLICT, error.getReason());
        }

        String logs = output.getAll();
        assertTrue(logs.contains("port=BoardService method=addBoard operation_id=" + operationId));
        assertTrue(logs.contains("channel=telegram arguments={number=8, pbn=<redacted>}"));
        assertTrue(logs.contains("result=42"));
        assertTrue(logs.contains("reason=SCHEDULE_CONFLICT"));
        assertFalse(logs.contains("private-pbn-data"));
    }

    @Test
    public void keepsSensitiveFieldsOutOfBothArgumentsAndResults(CapturedOutput output) {
        BoardHandResultDto hand = new BoardHandResultDto(Direction.N, "private-hand-data");
        assertEquals(hand, InputPortLog.call("BoardDealService", "restoreHand",
                List.of(new Argument("token", "private-token-data")), () -> hand));

        String logs = output.getAll();
        assertTrue(logs.contains("token=<redacted>"));
        assertTrue(logs.contains("restoredHand=<redacted>"));
        assertFalse(logs.contains("private-hand-data"));
        assertFalse(logs.contains("private-token-data"));
    }

    public static class TestBoardService implements BoardService {
        @Override
        public int addBoard(int number) {
            throw new BoardEntryStateException(BoardEntryStateException.Reason.SCHEDULE_CONFLICT);
        }

        @Override
        public int addBoard(int number, String pbn) {
            return 42;
        }
    }
}
