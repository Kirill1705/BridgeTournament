package thor.bridge_tournament.core.exception;

import lombok.Getter;

import java.util.UUID;

@Getter
public final class TeamMembershipException extends DomainConflictException {
    private final UUID tournamentId;
    private final Reason reason;

    public TeamMembershipException(UUID tournamentId, Reason reason) {
        super("Team membership conflict in tournament " + tournamentId + ": " + reason);
        this.tournamentId = tournamentId;
        this.reason = reason;
    }

    public enum Reason { ALREADY_REGISTERED, PAIR_ALREADY_IN_TEAM, PAIR_NOT_IN_TEAM, TEAM_DISSOLVED }
}
