package thor.bridge_tournament.core.port.input;

import thor.bridge_tournament.core.port.dto.tournament.PairDto;

import java.util.List;
import java.util.UUID;

public interface TournamentEntryOptionsService {
    boolean isDirectorTournamentWithMovement(UUID tdId);

    List<PairDto> getAvailableOpponents(UUID playerId, int boardNumber);

    /** All tournament pairs, including those with an existing result; excludes the first pair if selected. */
    List<PairDto> getAvailablePairsByTd(UUID tdId, int boardNumber, UUID firstPairPlayerId);
}
