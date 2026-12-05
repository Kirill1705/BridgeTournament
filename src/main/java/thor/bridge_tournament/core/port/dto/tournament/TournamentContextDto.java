package thor.bridge_tournament.core.port.dto.tournament;

import thor.bridge_tournament.core.domain.tournament.TournamentStatus;

import java.util.UUID;

public record TournamentContextDto(UUID id, TournamentStatus status, boolean withMovement, boolean teamsEnabled, boolean hasPair) {
    public TournamentContextDto(UUID id, TournamentStatus status, boolean withMovement) {
        this(id, status, withMovement, false, false);
    }

    public boolean supportsTeams() {
        return !withMovement && teamsEnabled;
    }
}
