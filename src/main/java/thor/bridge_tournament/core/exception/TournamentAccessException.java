package thor.bridge_tournament.core.exception;

import lombok.Getter;

import java.util.UUID;

@Getter
public final class TournamentAccessException extends DomainAccessDeniedException {
    private final UUID tournamentId;
    private final Reason reason;

    public TournamentAccessException(UUID tournamentId, Reason reason) {
        super("Tournament " + tournamentId + " denies access: " + reason);
        this.tournamentId = tournamentId;
        this.reason = reason;
    }

    public enum Reason {
        DIRECTOR_REQUIRED, PARTICIPANT_REQUIRED, FINISHED_HANDS_DIRECTOR_ONLY, RESULTS_NOT_PUBLISHED,
        PERSONAL_RESULTS_NOT_PUBLISHED, BOARD_NOT_PLAYED, OPPONENT_REQUIRED_FOR_CONFIRMATION, OWN_PAIR_REQUIRED
    }
}
