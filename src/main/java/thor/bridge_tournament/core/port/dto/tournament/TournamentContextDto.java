package thor.bridge_tournament.core.port.dto.tournament;

import thor.bridge_tournament.core.domain.tournament.TournamentStatus;

import java.util.UUID;

public record TournamentContextDto(UUID id, TournamentStatus status, boolean hasSchedule, boolean teamsEnabled,
                                   boolean hasPair, boolean teamMovement) {
    public TournamentContextDto(UUID id, TournamentStatus status, boolean hasSchedule) {
        this(id, status, hasSchedule, false, false);
    }

    public TournamentContextDto(UUID id, TournamentStatus status, boolean hasSchedule, boolean teamsEnabled, boolean hasPair) {
        this(id, status, hasSchedule, teamsEnabled, hasPair, false);
    }

    public boolean supportsTeams() {
        return teamMovement || teamsEnabled;
    }

    public boolean canChangeTeams() {
        return supportsTeams() && !teamMovement;
    }
}
