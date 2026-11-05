package thor.bridge_tournament.core;

import org.junit.jupiter.api.Test;
import thor.bridge_tournament.core.domain.BoardEntryResults;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

public class BoardEntryResultsTests {
    @Test
    public void sortsByDescendingDuplicatePointsWithStableOrderForTies() {
        BoardEntryDto low = entry(1);
        BoardEntryDto high = entry(2);
        BoardEntryDto tied = entry(3);
        Map<BoardEntryDto, Double> result = BoardEntryResults.sortProtocol(Map.of(low, -3d, high, 12d, tied, 12d));
        assertEquals(List.of(high, tied, low), List.copyOf(result.keySet()));
        assertEquals(List.of(12d, 12d, -3d), List.copyOf(result.values()));
        assertThrows(UnsupportedOperationException.class, () -> result.clear());
        assertTrue(BoardEntryResults.sortProtocol(Map.of()).isEmpty());
    }

    private BoardEntryDto entry(long id) {
        BoardEntryDto entry = mock(BoardEntryDto.class);
        when(entry.id()).thenReturn(new UUID(0, id));
        return entry;
    }
}
