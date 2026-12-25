package thor.bridge_tournament.infrastructure.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import thor.bridge_tournament.core.port.output.repository.DirectorInvitationRepository;

import java.util.Optional;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class DirectorInvitationRepositoryImpl implements DirectorInvitationRepository {
    private final JdbcTemplate jdbc;

    @Override
    public void save(UUID token, UUID tournament, UUID director, long telegramId) {
        jdbc.update("""
                INSERT INTO telegram_director_invitations (id, tournament_id, user_id, telegram_id)
                VALUES (?, ?, ?, ?)
                ON CONFLICT (tournament_id, user_id) DO UPDATE SET id = excluded.id, telegram_id = excluded.telegram_id
                """, token, tournament, director, telegramId);
    }

    @Override
    public Optional<Target> consume(UUID token, UUID director, long telegramId) {
        // Take locks in the same order as assignment. A replacement invitation invalidates the previous token.
        Optional<UUID> target = jdbc.query("""
                SELECT t.id FROM tournaments t JOIN telegram_director_invitations i ON i.tournament_id = t.id
                WHERE i.id = ? AND i.user_id = ? AND i.telegram_id = ? AND NOT t.removed AND t.status <> 'FINISHED'
                FOR UPDATE OF t
                """, (row, index) -> row.getObject(1, UUID.class), token, director, telegramId).stream().findFirst();
        if (target.isEmpty()) return Optional.empty();
        return jdbc.query("""
                DELETE FROM telegram_director_invitations i USING tournaments t, tournament_tds td, users u
                WHERE i.id = ? AND i.tournament_id = t.id AND td.tournament_id = t.id AND td.td_id = i.user_id
                    AND u.id = i.user_id AND NOT u.removed
                RETURNING t.id, t.name
                """, (row, index) -> new Target(row.getObject(1, UUID.class), row.getString(2)), token).stream().findFirst();
    }
}
