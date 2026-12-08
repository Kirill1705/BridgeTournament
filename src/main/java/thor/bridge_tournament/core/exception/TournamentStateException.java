package thor.bridge_tournament.core.exception;

import lombok.Getter;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;

import java.util.UUID;

@Getter
public final class TournamentStateException extends DomainConflictException {
    private final UUID tournamentId;
    private final TournamentStatus status;
    private final Operation operation;

    public TournamentStateException(UUID tournamentId, TournamentStatus status, Operation operation) {
        super("Tournament " + tournamentId + " does not allow " + operation + " in " + status);
        this.tournamentId = tournamentId;
        this.status = status;
        this.operation = operation;
    }

    public enum Operation {
        START, PUBLISH_RESULTS, FINISH, CHANGE_SETUP, REQUIRE_STARTED, REGISTER, LEAVE,
        CHANGE_PARTICIPANTS, REPLACE_PLAYER, ENTER_RESULT, CORRECT_EXISTING_RESULT, WITHDRAW_BOARD, CLEAR_DEAL,
        OVERWRITE_HAND, CONFIRM_STATUS_CHANGE, CANCEL_START
    }
}
