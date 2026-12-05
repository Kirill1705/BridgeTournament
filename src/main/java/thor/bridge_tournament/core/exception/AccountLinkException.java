package thor.bridge_tournament.core.exception;

import lombok.Getter;

@Getter
public final class AccountLinkException extends DomainConflictException {
    private final Reason reason;

    public AccountLinkException(Reason reason) {
        super("External account link conflict: " + reason);
        this.reason = reason;
    }

    public enum Reason { USERNAME_LINKED, PROVIDER_ALREADY_LINKED, ACCOUNT_LINKED }
}
