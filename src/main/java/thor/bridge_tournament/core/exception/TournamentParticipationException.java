package thor.bridge_tournament.core.exception;

import lombok.Getter;

import java.util.UUID;

@Getter
public final class TournamentParticipationException extends DomainConflictException {
    private final UUID tournamentId;
    private final Reason reason;

    public TournamentParticipationException(UUID tournamentId, Reason reason) {
        super("Tournament " + tournamentId + " participation conflict: " + reason);
        this.tournamentId = tournamentId;
        this.reason = reason;
    }

    public enum Reason {
        ALREADY_REGISTERED, PLAYER_ALREADY_PAIRED, PLAYER_NOT_PARTICIPATING, REPLACEMENT_ALREADY_PARTICIPATING,
        PAIR_REQUIRED, PAIR_REMOVED, OPPONENTS_NOT_PAIRED, NOT_ENOUGH_PAIRS, TOURNAMENT_SCOPED_PLAYER
    }
}
