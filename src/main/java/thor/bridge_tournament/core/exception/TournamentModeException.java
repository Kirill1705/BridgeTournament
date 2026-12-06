package thor.bridge_tournament.core.exception;

import lombok.Getter;

import java.util.UUID;

@Getter
public final class TournamentModeException extends DomainConflictException {
    private final UUID tournamentId;
    private final Requirement requirement;

    public TournamentModeException(UUID tournamentId, Requirement requirement) {
        super("Tournament " + tournamentId + " does not meet " + requirement);
        this.tournamentId = tournamentId;
        this.requirement = requirement;
    }

    public enum Requirement { MOVEMENT, FREE_MOVEMENT, TEAM_MOVEMENT, TEAMS_ENABLED }
}
