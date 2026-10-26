package thor.bridge_tournament.core.port.dto.board;

import java.util.UUID;

/** The user's last submission, independent of approvals and later edits by another writer. */
public record LastBoardEntryDto(UUID entryId, int revision, String countType, double impTrimFraction,
                               boolean directorEntry) {}
