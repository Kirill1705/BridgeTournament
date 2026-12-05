package thor.bridge_tournament.core.exception;

import lombok.Getter;
import thor.bridge_tournament.core.port.dto.tournament.TournamentEntryConflictDto;

import java.util.List;

@Getter
public class TournamentEntryConflictException extends DomainConflictException {
    private final int boardNumber;
    private final List<TournamentEntryConflictDto> conflicts;

    public TournamentEntryConflictException(int boardNumber, List<TournamentEntryConflictDto> conflicts) {
        super("The selected pairs have conflicting meetings on board " + boardNumber);
        this.boardNumber = boardNumber;
        this.conflicts = List.copyOf(conflicts);
    }
}
