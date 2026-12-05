package thor.bridge_tournament.core.exception;

public class ResourceNotFoundException extends DomainValidationException {
    public ResourceNotFoundException(String message) {
        super(message);
    }
}
