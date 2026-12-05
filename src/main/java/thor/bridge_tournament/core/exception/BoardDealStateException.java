package thor.bridge_tournament.core.exception;

import lombok.Getter;

@Getter
public final class BoardDealStateException extends DomainConflictException {
    private final int boardId;
    private final Reason reason;

    public BoardDealStateException(int boardId, Reason reason) {
        super("Board " + boardId + " deal conflict: " + reason);
        this.boardId = boardId;
        this.reason = reason;
    }

    public enum Reason { DEAL_CHANGED, TOURNAMENT_LINKS_CHANGED, COMPLETE_DEAL_REQUIRED, ALL_HANDS_PRESENT, THREE_HANDS_REQUIRED }
}
