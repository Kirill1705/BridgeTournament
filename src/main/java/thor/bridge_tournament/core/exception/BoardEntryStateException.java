package thor.bridge_tournament.core.exception;

import lombok.Getter;

@Getter
public final class BoardEntryStateException extends DomainConflictException {
    private final Reason reason;

    public BoardEntryStateException(Reason reason) {
        super("Board entry conflict: " + reason);
        this.reason = reason;
    }

    public enum Reason {
        ALREADY_WRITTEN, PAIR_IN_ANOTHER_MEETING, OPPONENTS_IN_ANOTHER_MEETING, SIDE_ALREADY_ASSIGNED,
        MEETING_CHANGED, NO_MEETING_IN_SCHEDULE, OTHER_PARTICIPANTS_IN_MEETING, NO_UNRECORDED_BOARDS,
        NO_RESULT_FOR_PAIR, WITHDRAWAL_CHANGED, CONFIRMATION_STALE, LAST_ENTRY_CHANGED, SCHEDULE_CONFLICT
    }
}
