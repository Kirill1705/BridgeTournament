package thor.bridge_tournament.core.port.output.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TelegramAccountChangeRepository {
    void rememberContact(long telegramId, String username);

    Optional<Long> findContact(String username);

    void save(Change request);

    List<Change> findWaiting(String username);

    boolean claimNotification(UUID requestId, long telegramId);

    void releaseNotification(UUID requestId, long telegramId);

    Optional<Change> findForUpdate(UUID requestId);

    void delete(UUID requestId);

    record Change(UUID id, UUID userId, long previousTelegramId, String sourceLabel, String targetUsername,
                  Long notifiedTelegramId, Instant expiresAt) {}
}
