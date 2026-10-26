package thor.bridge_tournament.core.port.input;

import thor.bridge_tournament.core.port.dto.board.BoardEntryEditDto;
import thor.bridge_tournament.core.port.dto.board.PairBoardResult;
import thor.bridge_tournament.core.port.dto.board.RawBoardEntry;

import java.util.UUID;

public interface BoardEntryEditService {
    BoardEntryEditDto getLastEntry(UUID userId);

    PairBoardResult updateLastEntry(UUID userId, UUID entryId, int revision, RawBoardEntry entry);
}
