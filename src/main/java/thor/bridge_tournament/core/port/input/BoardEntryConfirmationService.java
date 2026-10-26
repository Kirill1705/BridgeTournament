package thor.bridge_tournament.core.port.input;

import thor.bridge_tournament.core.port.dto.board.BoardEntryConfirmationOutcome;

import java.util.UUID;

public interface BoardEntryConfirmationService {
    BoardEntryConfirmationOutcome confirm(UUID userId, UUID entryId, int revision);

    BoardEntryConfirmationOutcome reject(UUID userId, UUID entryId, int revision);
}
