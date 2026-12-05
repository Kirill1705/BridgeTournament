package thor.bridge_tournament.localapi.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;
import java.util.UUID;

@ConfigurationProperties("bridge.local-api")
public record LocalApiAccounts(List<Account> accounts) {
    public record Account(String name, UUID userId, String password, boolean admin) {}
}
