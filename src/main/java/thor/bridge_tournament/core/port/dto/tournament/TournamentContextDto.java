package thor.bridge_tournament.core.port.dto.tournament;

import thor.bridge_tournament.core.domain.tournament.TournamentStatus;

import java.util.UUID;

public record TournamentContextDto(UUID id, TournamentStatus status, boolean withMovement, boolean teamsEnabled,
                                   boolean hasPair, boolean teamMovement) {
    public TournamentContextDto(UUID id, TournamentStatus status, boolean withMovement) {
        this(id, status, withMovement, false, false);
    }

    public TournamentContextDto(UUID id, TournamentStatus status, boolean withMovement, boolean teamsEnabled, boolean hasPair) {
        this(id, status, withMovement, teamsEnabled, hasPair, false);
    }

    public boolean supportsTeams() {
        return teamMovement || teamsEnabled && (!withMovement || status == TournamentStatus.CREATED);
    }

    public boolean canChangeTeams() {
        return supportsTeams() && !teamMovement;
    }
}
