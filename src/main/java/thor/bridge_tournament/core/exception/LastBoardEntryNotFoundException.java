package thor.bridge_tournament.core.exception;

import lombok.Getter;

@Getter
public final class LastBoardEntryNotFoundException extends ResourceNotFoundException {
    private final boolean removed;

    public LastBoardEntryNotFoundException(boolean removed) {
        super(removed ? "Last submitted entry was removed" : "No last submitted entry");
        this.removed = removed;
    }
}
