package thor.bridge_tournament.core.port.dto.tournament;

import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import java.util.List;
import java.util.UUID;

public record TournamentDto(
        UUID id,
        UUID ownerId,
        List<UUID> tds,
        String countType,
        Integer boards,
        Integer rounds,
        String name,
        TournamentStatus status,
        boolean withMovement,
        boolean teamMovement
) {
    public TournamentDto(UUID id, UUID ownerId, List<UUID> tds, String countType, Integer boards, Integer rounds,
                         String name, TournamentStatus status, boolean withMovement) {
        this(id, ownerId, tds, countType, boards, rounds, name, status, withMovement, false);
    }
}
