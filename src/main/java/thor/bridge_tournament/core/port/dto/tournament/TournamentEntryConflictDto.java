package thor.bridge_tournament.core.port.dto.tournament;

import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;

import java.util.UUID;

/** A meeting and its current result as shown to the director before replacement. */
public record TournamentEntryConflictDto(UUID meetingId, PairDto ns, PairDto ew, BoardEntryDto entry) {}
