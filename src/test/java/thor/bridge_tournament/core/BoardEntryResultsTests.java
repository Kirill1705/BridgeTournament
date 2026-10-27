package thor.bridge_tournament.core;

import org.junit.jupiter.api.Test;
import thor.bridge_tournament.core.domain.BoardEntryResults;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BoardEntryResultsTests {
    @Test
    void sortsByDescendingDuplicatePointsWithStableOrderForTies() {
        var low = entry(1);
        var high = entry(2);
        var tied = entry(3);
        var result = BoardEntryResults.sortProtocol(Map.of(low, -3d, high, 12d, tied, 12d));
        assertEquals(List.of(high, tied, low), List.copyOf(result.keySet()));
        assertEquals(List.of(12d, 12d, -3d), List.copyOf(result.values()));
        assertThrows(UnsupportedOperationException.class, () -> result.clear());
        assertTrue(BoardEntryResults.sortProtocol(Map.of()).isEmpty());
    }

    private BoardEntryDto entry(long id) {
        var entry = mock(BoardEntryDto.class);
        when(entry.id()).thenReturn(new UUID(0, id));
        return entry;
    }
}
