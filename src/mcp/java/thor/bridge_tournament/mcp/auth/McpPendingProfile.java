package thor.bridge_tournament.mcp.auth;

import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;

import java.security.Principal;

/** A Telegram identity proved by the consent callback, before the user has completed registration. */
public record McpPendingProfile(long telegramId, String username) implements Principal {
    public static final String PREFIX = "telegram:";

    @Override
    public String getName() {
        return PREFIX + telegramId;
    }

    public ExternalIdentity identity() {
        return new ExternalIdentity(IdentityProvider.TELEGRAM, Long.toString(telegramId));
    }
}
