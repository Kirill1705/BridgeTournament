package thor.bridge_tournament.infrastructure.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.port.output.repository.UserProfileMergeRepository;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class UserProfileMergeRepositoryImpl implements UserProfileMergeRepository {
    private static final List<Reference> REFERENCES = List.of(
            new Reference("tournaments", "owner_id"),
            new Reference("pairs", "first_player_id"),
            new Reference("pairs", "second_player_id"),
            new Reference("board_entries", "writer_id"),
            new Reference("movements", "author_id"));

    private final JdbcClient jdbc;

    @Override
    public void merge(UUID source, UUID target) {
        Map<String, UUID> ids = Map.of("source", source, "target", target);
        List<UUID> profiles = jdbc.sql("""
                SELECT id FROM users WHERE id IN (:source, :target) AND NOT removed ORDER BY id FOR UPDATE
                """).params(ids).query(UUID.class).list();
        if (profiles.size() != 2) throw new DomainValidationException("Один из профилей уже изменился. Создайте новый запрос.");
        validate(ids);
        coalesceMembership(ids, "tournament_tds", "td_id");
        coalesceMembership(ids, "tournament_players", "player_id");
        for (Reference reference : REFERENCES) {
            update("UPDATE %s SET %s = :source WHERE %s = :target"
                    .formatted(reference.table(), reference.column(), reference.column()), ids);
        }
        update("""
                DELETE FROM tournament_players waiting
                USING tournament_pairs membership JOIN pairs pair ON pair.id = membership.pair_id
                WHERE waiting.player_id = :source AND waiting.tournament_id = membership.tournament_id
                  AND :source IN (pair.first_player_id, pair.second_player_id)
                """, ids);
        update("""
                INSERT INTO users_current (user_id, td, player)
                SELECT :source, td, player FROM users_current WHERE user_id = :target
                ON CONFLICT (user_id) DO UPDATE SET
                    td = CASE WHEN coalesce(users_current.player, EXCLUDED.player) <> coalesce(users_current.td, EXCLUDED.td)
                              THEN NULL ELSE coalesce(users_current.td, EXCLUDED.td) END,
                    player = coalesce(users_current.player, EXCLUDED.player)
                """, ids);
        update("DELETE FROM users_current WHERE user_id = :target", ids);
        update("""
                INSERT INTO last_board_entries (user_id, board_entry_id, revision, count_type, imp_trim_fraction, director_entry)
                SELECT :source, board_entry_id, revision, count_type, imp_trim_fraction, director_entry
                FROM last_board_entries WHERE user_id = :target ON CONFLICT (user_id) DO NOTHING
                """, ids);
        update("DELETE FROM last_board_entries WHERE user_id = :target", ids);
        update("DELETE FROM pending_external_accounts WHERE user_id = :target", ids);
        update("DELETE FROM external_accounts WHERE user_id = :target AND provider = 'TELEGRAM'", ids);
        update("UPDATE users SET removed = true, username = NULL, updated_at = now() WHERE id = :target", ids);
    }

    private void validate(Map<String, UUID> ids) {
        if (exists("""
                SELECT EXISTS (
                    SELECT 1 FROM tournament_pairs source_membership
                    JOIN pairs source_pair ON source_pair.id = source_membership.pair_id
                    JOIN tournament_pairs target_membership ON target_membership.tournament_id = source_membership.tournament_id
                    JOIN pairs target_pair ON target_pair.id = target_membership.pair_id
                    WHERE :source IN (source_pair.first_player_id, source_pair.second_player_id)
                      AND :target IN (target_pair.first_player_id, target_pair.second_player_id)
                    UNION ALL
                    SELECT 1 FROM pairs WHERE :source IN (first_player_id, second_player_id)
                        AND :target IN (first_player_id, second_player_id)
                )
                """, ids)) {
            throw new DomainValidationException("У обоих профилей уже есть место в паре одного турнира. "
                    + "Объединение остановлено, обе записи сохранены.");
        }
        if (exists("""
                SELECT EXISTS (
                    SELECT 1 FROM board_entries source_result
                    JOIN board_entries target_result ON source_result.board_id = target_result.board_id
                    WHERE source_result.writer_id = :source AND source_result.ns IS NULL AND source_result.ew IS NULL
                      AND NOT source_result.removed
                      AND target_result.writer_id = :target AND target_result.ns IS NULL AND target_result.ew IS NULL
                      AND NOT target_result.removed
                )
                """, ids)) {
            throw new DomainValidationException("У обоих профилей есть результаты вне турнира на одной сдаче. "
                    + "Объединение остановлено, оба результата сохранены.");
        }
    }

    private void coalesceMembership(Map<String, UUID> ids, String table, String column) {
        update("""
                DELETE FROM %1$s target USING %1$s source
                WHERE target.tournament_id = source.tournament_id AND target.%2$s = :target AND source.%2$s = :source
                """.formatted(table, column), ids);
        update("UPDATE %s SET %s = :source WHERE %s = :target".formatted(table, column, column), ids);
    }

    private boolean exists(String sql, Map<String, UUID> ids) {
        return jdbc.sql(sql).params(ids).query(Boolean.class).single();
    }

    private void update(String sql, Map<String, UUID> ids) {
        jdbc.sql(sql).params(ids).update();
    }

    private record Reference(String table, String column) {
    }
}
