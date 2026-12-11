package thor.bridge_tournament.infrastructure.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import thor.bridge_tournament.core.port.output.repository.TelegramAccountChangeRepository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class TelegramAccountChangeRepositoryImpl implements TelegramAccountChangeRepository {
    private final JdbcTemplate jdbc;

    @Override
    public void rememberContact(long telegramId, String username) {
        if (username != null) {
            jdbc.update("UPDATE telegram_private_contacts SET username = NULL WHERE username = ? AND telegram_id <> ?",
                    username, telegramId);
        }
        jdbc.update("""
                INSERT INTO telegram_private_contacts (telegram_id, username) VALUES (?, ?)
                ON CONFLICT (telegram_id) DO UPDATE SET username = EXCLUDED.username
                WHERE telegram_private_contacts.username IS DISTINCT FROM EXCLUDED.username
                """, telegramId, username);
    }

    @Override
    public Optional<Long> findContact(String username) {
        return jdbc.query("SELECT telegram_id FROM telegram_private_contacts WHERE username = ?",
                (row, index) -> row.getLong("telegram_id"), username).stream().findFirst();
    }

    @Override
    public void save(Change request) {
        jdbc.update("DELETE FROM telegram_account_changes WHERE expires_at <= now()");
        jdbc.update("""
                INSERT INTO telegram_account_changes (id, user_id, previous_telegram_id, source_label, target_username, expires_at)
                VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT (user_id) DO UPDATE SET id = EXCLUDED.id, previous_telegram_id = EXCLUDED.previous_telegram_id,
                    source_label = EXCLUDED.source_label, target_username = EXCLUDED.target_username,
                    expires_at = EXCLUDED.expires_at, notified_telegram_id = NULL
                """, request.id(), request.userId(), request.previousTelegramId(), request.sourceLabel(), request.targetUsername(),
                Timestamp.from(request.expiresAt()));
    }

    @Override
    public List<Change> findWaiting(String username) {
        return jdbc.query("""
                SELECT * FROM telegram_account_changes
                WHERE target_username = ? AND notified_telegram_id IS NULL AND expires_at > now()
                """, this::change, username);
    }

    @Override
    public boolean claimNotification(UUID requestId, long telegramId) {
        return jdbc.update("""
                UPDATE telegram_account_changes SET notified_telegram_id = ?
                WHERE id = ? AND notified_telegram_id IS NULL AND expires_at > now()
                """, telegramId, requestId) == 1;
    }

    @Override
    public void releaseNotification(UUID requestId, long telegramId) {
        jdbc.update("UPDATE telegram_account_changes SET notified_telegram_id = NULL WHERE id = ? AND notified_telegram_id = ?",
                requestId, telegramId);
    }

    @Override
    public Optional<Change> findForUpdate(UUID requestId) {
        return jdbc.query("SELECT * FROM telegram_account_changes WHERE id = ? AND expires_at > now() FOR UPDATE",
                this::change, requestId).stream().findFirst();
    }

    @Override
    public void delete(UUID requestId) {
        jdbc.update("DELETE FROM telegram_account_changes WHERE id = ?", requestId);
    }

    private Change change(ResultSet row, int index) throws SQLException {
        return new Change(row.getObject("id", UUID.class), row.getObject("user_id", UUID.class),
                row.getLong("previous_telegram_id"), row.getString("source_label"), row.getString("target_username"),
                row.getObject("notified_telegram_id", Long.class), row.getTimestamp("expires_at").toInstant());
    }
}
