package thor.bridge_tournament.core.exception;

public class DomainAccessDeniedException extends DomainValidationException {
    public DomainAccessDeniedException(String message) {
        super(message);
    }
}
