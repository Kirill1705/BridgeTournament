package thor.bridge_tournament.infrastructure.jpa.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;
import thor.bridge_tournament.infrastructure.jpa.TournamentEntity;
import thor.bridge_tournament.core.port.dto.tournament.TournamentSummaryDto;

import java.time.Instant;

import java.util.List;
import java.util.UUID;

public interface TournamentJpaRepository extends JpaRepository<TournamentEntity, UUID> {
    @Query("""
            SELECT new thor.bridge_tournament.core.port.dto.tournament.TournamentSummaryDto(t.id, t.name)
            FROM TournamentEntity t WHERE t.createdTime >= :from AND t.createdTime <= :to
            ORDER BY t.createdTime DESC, t.id
            """)
    List<TournamentSummaryDto> findCreatedBetween(Instant from, Instant to);

    @Modifying
    @Transactional
    @Query(value = "INSERT INTO tournament_players(tournament_id, player_id) VALUES (:tournamentId, :playerId)", nativeQuery = true)
    void addPlayerToTournament(UUID tournamentId, UUID playerId);

    @Modifying
    @Transactional
    @Query(value = "DELETE FROM tournament_players WHERE tournament_id = :tournamentId", nativeQuery = true)
    void removeAllPlayers(UUID tournamentId);

    @Modifying
    @Transactional
    @Query(value = "DELETE FROM tournament_players WHERE tournament_id = :tournamentId AND player_id IN (:playerIds)", nativeQuery = true)
    void removePlayers(UUID tournamentId, List<UUID> playerIds);

    @Query(value = "SELECT player_id FROM tournament_players WHERE tournament_id = :tournamentId", nativeQuery = true)
    List<UUID> getAllPlayers(UUID tournamentId);

    @Modifying
    @Transactional
    @Query(value = "INSERT INTO tournament_pairs(tournament_id, pair_id) VALUES (:tournamentId, :pairId)", nativeQuery = true)
    void addPairToTournament(UUID tournamentId, UUID pairId);

    @Modifying
    @Transactional
    @Query(value = "DELETE FROM tournament_pairs WHERE tournament_id = :tournamentId AND pair_id = :pairId", nativeQuery = true)
    void removePairFromTournament(UUID tournamentId, UUID pairId);

    @Query(value = "SELECT p.id FROM pairs p JOIN tournament_pairs tp ON p.id = tp.pair_id WHERE tp.tournament_id = :tournamentId", nativeQuery = true)
    List<UUID> getAllPairs(UUID tournamentId);

    @Query(value = """
            SELECT u.id FROM users u
            WHERE u.removed = false AND u.id IN (
                SELECT player_id FROM tournament_players WHERE tournament_id = :tournamentId
                UNION
                SELECT p.first_player_id FROM pairs p JOIN tournament_pairs tp ON tp.pair_id = p.id
                WHERE tp.tournament_id = :tournamentId
                UNION
                SELECT p.second_player_id FROM pairs p JOIN tournament_pairs tp ON tp.pair_id = p.id
                WHERE tp.tournament_id = :tournamentId
            )
            """, nativeQuery = true)
    List<UUID> getAllPlayerIds(UUID tournamentId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE pairs SET
                first_player_id = CASE WHEN first_player_id = :playerId THEN :replacementId ELSE first_player_id END,
                second_player_id = CASE WHEN second_player_id = :playerId THEN :replacementId ELSE second_player_id END
            WHERE id IN (SELECT pair_id FROM tournament_pairs WHERE tournament_id = :tournamentId)
                AND (first_player_id = :playerId OR second_player_id = :playerId)
            """, nativeQuery = true)
    void changePairPlayer(UUID tournamentId, UUID playerId, UUID replacementId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "UPDATE tournament_players SET player_id = :replacementId WHERE tournament_id = :tournamentId AND player_id = :playerId", nativeQuery = true)
    void changeUnpairedPlayer(UUID tournamentId, UUID playerId, UUID replacementId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE board_entries be SET writer_id = :replacementId
            WHERE be.writer_id = :playerId AND be.status = 'DRAFT' AND be.removed = false
                AND EXISTS (
                    SELECT 1 FROM tournament_node_entries tne
                    JOIN tournament_nodes tn ON tn.id = tne.node_id
                    WHERE tne.board_entry_id = be.id AND tn.tournament_id = :tournamentId
                )
            """, nativeQuery = true)
    void changeDraftWriter(UUID tournamentId, UUID playerId, UUID replacementId);
}
