package thor.bridge_tournament.core.port.input;

import thor.bridge_tournament.core.port.dto.tournament.PairDto;

import java.util.List;
import java.util.UUID;

public interface TournamentEntryOptionsService {
    DirectorEntryContext getDirectorEntryContext(UUID tdId);

    List<PairDto> getAvailableOpponents(UUID playerId, int boardNumber);

    List<PairDto> getAvailableOpponentsOutsideMovement(UUID playerId, int boardNumber);

    /** In a finished tournament, returns only the pairs with a saved result on the board. */
    List<PairDto> getAvailablePairsByTd(UUID tdId, int boardNumber, UUID firstPairPlayerId);

    record DirectorEntryContext(boolean withMovement, boolean correctionOnly) {}
}
