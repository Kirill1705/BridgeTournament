package thor.bridge_tournament.mcp.auth;

import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.port.output.TransactionalManager;
import thor.bridge_tournament.core.port.output.repository.ExternalAccountRepository;
import thor.bridge_tournament.core.service.TelegramAccountChangeService;
import thor.bridge_tournament.mcp.McpApplication;
import thor.bridge_tournament.mcp.McpProperties;
import thor.bridge_tournament.mcp.McpRoutes;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

@RestController
@Profile(McpApplication.PROFILE)
public class McpLoginController {
    private final McpLoginRequests logins;
    private final McpProperties properties;
    private final McpTelegramConsentHandler telegramConsent;
    private final TelegramClient telegramClient;
    private final McpAuthorizations authorizations;
    private final ExternalAccountRepository accounts;
    private final TransactionalManager transactions;

    public McpLoginController(McpLoginRequests logins, McpProperties properties, McpTelegramConsentHandler telegramConsent,
                              TelegramClient telegramClient, McpAuthorizations authorizations, ExternalAccountRepository accounts,
                              TransactionalManager transactions) {
        this.logins = logins;
        this.properties = properties;
        this.telegramConsent = telegramConsent;
        this.telegramClient = telegramClient;
        this.authorizations = authorizations;
        this.accounts = accounts;
        this.transactions = transactions;
    }

    @GetMapping({McpRoutes.RESOURCE_METADATA, McpRoutes.RESOURCE_METADATA_ROOT})
    public Map<String, Object> protectedResource() {
        return Map.of("resource", properties.resource(), "scopes_supported", List.of(McpSecurity.READ_SCOPE, McpSecurity.WRITE_SCOPE),
                "bearer_methods_supported", List.of("header"), "telegram_auth",
                Map.of("start_endpoint", properties.issuer() + McpRoutes.AUTH_START,
                        "token_endpoint", properties.issuer() + McpRoutes.AUTH_TOKEN));
    }

    @PostMapping(value = McpRoutes.AUTH_START, consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, ?>> start(@RequestBody StartInput input) {
        String username = TelegramAccountChangeService.normalizeUsername(input.username());
        if (username == null) return error(HttpStatus.BAD_REQUEST, "invalid_username");
        String scope = input.scope() == null ? McpSecurity.READ_SCOPE : input.scope();
        if (!McpSecurity.READ_SCOPE.equals(scope) && !McpSecurity.READ_WRITE_SCOPE.equals(scope)) {
            return error(HttpStatus.BAD_REQUEST, "invalid_scope");
        }
        return logins.start(username, scope).map(challenge -> {
            telegramConsent.requestConsent(challenge, username, scope, telegramClient);
            return response(HttpStatus.ACCEPTED, Map.of("device_code", challenge.deviceCode(),
                    "user_code", challenge.userCode(), "expires_in", challenge.expiresIn(),
                    "interval", McpLoginRequests.POLL_INTERVAL_SECONDS));
        }).orElseGet(() -> error(HttpStatus.TOO_MANY_REQUESTS, "too_many_requests"));
    }

    @PostMapping(value = McpRoutes.AUTH_TOKEN, consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, ?>> token(@RequestBody TokenInput input) {
        McpLoginRequests.Exchange result = logins.exchange(input.device_code(), this::issue);
        if (result.error() != null) {
            return switch (result.error()) {
                case "access_denied" -> error(HttpStatus.FORBIDDEN, result.error());
                case "expired_token" -> error(HttpStatus.GONE, result.error());
                case "slow_down" -> ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                        .header(HttpHeaders.RETRY_AFTER, Integer.toString(McpLoginRequests.POLL_INTERVAL_SECONDS))
                        .cacheControl(CacheControl.noStore()).body(Map.of("error", result.error()));
                default -> error(HttpStatus.ACCEPTED, result.error());
            };
        }
        return response(HttpStatus.OK, Map.of("access_token", result.accessToken(), "token_type", "Bearer", "scope", result.scope()));
    }

    private Optional<String> issue(McpLoginRequests.Grant grant) {
        ExternalIdentity identity = new ExternalIdentity(IdentityProvider.TELEGRAM, Long.toString(grant.telegramId()));
        return transactions.executeTransactional(() -> {
            // Serialize token issuance with Telegram re-linking and profile merges.
            accounts.findUserIdForUpdate(identity);
            if (!Objects.equals(grant.userId(), telegramConsent.linkedUser(grant.telegramId()))) return Optional.empty();
            String subject = grant.userId() == null ? new McpPendingProfile(grant.telegramId(), grant.username()).getName() : grant.userId().toString();
            return Optional.of(authorizations.issue(subject, grant.scope(), grant.userId() == null ? grant.username() : null));
        });
    }

    private static ResponseEntity<Map<String, ?>> error(HttpStatus status, String code) {
        return response(status, Map.of("error", code));
    }

    private static ResponseEntity<Map<String, ?>> response(HttpStatus status, Map<String, ?> body) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(body);
    }

    public record StartInput(String username, String scope) {}

    public record TokenInput(String device_code) {}
}
