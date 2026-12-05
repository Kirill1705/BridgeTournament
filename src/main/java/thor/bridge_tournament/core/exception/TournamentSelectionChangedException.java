package thor.bridge_tournament.core.exception;

import lombok.Getter;

import java.util.UUID;

@Getter
public final class TournamentSelectionChangedException extends DomainConflictException {
    private final UUID expected;
    private final UUID current;

    public TournamentSelectionChangedException(UUID expected, UUID current) {
        super("Current tournament changed from " + expected + " to " + current);
        this.expected = expected;
        this.current = current;
    }
}
