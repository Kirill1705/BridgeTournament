package thor.bridge_tournament.core.exception;

public class DomainConflictException extends DomainValidationException {
    public DomainConflictException(String message) {
        super(message);
    }
}
