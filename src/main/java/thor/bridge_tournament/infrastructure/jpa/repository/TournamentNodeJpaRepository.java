package thor.bridge_tournament.infrastructure.jpa.repository;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;
import thor.bridge_tournament.infrastructure.jpa.TournamentNodeEntity;

import java.util.List;
import java.util.Set;
import java.util.Optional;
import java.util.UUID;

public interface TournamentNodeJpaRepository extends JpaRepository<TournamentNodeEntity, UUID> {
    @Query(value = """
        SELECT EXISTS (
            SELECT 1 FROM tournament_node_entries tne
            JOIN tournament_nodes tn ON tn.id = tne.node_id
            JOIN board_entries be ON be.id = tne.board_entry_id
            WHERE tn.tournament_id = :tournamentId AND be.removed = false
        )
        """, nativeQuery = true)
    boolean hasActiveEntries(UUID tournamentId);

    @Modifying(flushAutomatically = true)
    @Query(value = """
        DELETE FROM tournament_node_entries WHERE node_id IN (
            SELECT id FROM tournament_nodes WHERE tournament_id = :tournamentId
        )
        """, nativeQuery = true)
    void deleteEntryLinks(UUID tournamentId);

    @Modifying
    @Query(value = """
        DELETE FROM tournament_node_boards WHERE node_id IN (
            SELECT id FROM tournament_nodes WHERE tournament_id = :tournamentId
        )
        """, nativeQuery = true)
    void deleteBoardLinks(UUID tournamentId);

    @Modifying
    @Query(value = "DELETE FROM tournament_nodes WHERE tournament_id = :tournamentId", nativeQuery = true)
    void deleteSchedule(UUID tournamentId);

    @Query("SELECT coalesce(max(tn.round), 0) FROM TournamentNodeEntity tn WHERE tn.tournamentId = :tournamentId")
    int getRoundsCount(UUID tournamentId);

    @EntityGraph(attributePaths = {
            "ns.firstPlayer", "ns.secondPlayer", "ew.firstPlayer", "ew.secondPlayer", "boards"})
    @Query("""
        SELECT DISTINCT tn FROM TournamentNodeEntity tn JOIN tn.boards board
        WHERE tn.tournamentId = :tournamentId AND board = :boardNumber
        """)
    List<TournamentNodeEntity> findByBoardNumber(UUID tournamentId, int boardNumber);

    @EntityGraph(attributePaths = {"ns.firstPlayer", "ns.secondPlayer", "ew.firstPlayer", "ew.secondPlayer", "boards"})
    @Query("""
        SELECT DISTINCT tn FROM TournamentNodeEntity tn JOIN tn.boards board
        WHERE tn.tournamentId = :tournamentId AND board = :boardNumber AND EXISTS (
            SELECT tne.id.boardEntryId FROM TournamentNodeEntryEntity tne
            JOIN BoardEntryEntity be ON be.id = tne.id.boardEntryId
            WHERE tne.id.nodeId = tn.id AND be.board.number = :boardNumber AND be.removed = false
        )
        """)
    List<TournamentNodeEntity> findRecordedMeetings(UUID tournamentId, int boardNumber);

    @Query(value = """
        SELECT DISTINCT member.player_id FROM tournament_nodes tn
        JOIN pairs p ON p.id IN (tn.ns, tn.ew)
        CROSS JOIN LATERAL (VALUES (p.first_player_id), (p.second_player_id)) AS member(player_id)
        WHERE tn.tournament_id = :tournamentId AND tn.round > 0
        """, nativeQuery = true)
    Set<UUID> findScheduledPlayerIds(UUID tournamentId);

    @Query(value = """
        SELECT DISTINCT participant.pair_id FROM tournament_nodes tn
        JOIN tournament_node_entries tne ON tne.node_id = tn.id
        JOIN board_entries be ON be.id = tne.board_entry_id
        CROSS JOIN LATERAL (VALUES (tn.ns), (tn.ew)) AS participant(pair_id)
        WHERE tn.tournament_id = :tournamentId AND tn.round = 0 AND be.removed = false
            AND participant.pair_id IS NOT NULL
        """, nativeQuery = true)
    List<UUID> findPairsWithFreeResults(UUID tournamentId);

    @Query(value = """
        SELECT DISTINCT pair_id FROM tournament_nodes tn
        CROSS JOIN LATERAL (VALUES (tn.ns), (tn.ew)) AS participant(pair_id)
        JOIN tournament_node_entries tne ON tne.node_id = tn.id
        JOIN board_entries be ON be.id = tne.board_entry_id
        JOIN boards b ON b.id = be.board_id
        WHERE tn.tournament_id = :tournamentId AND b.number = :boardNumber AND be.removed = false
        """, nativeQuery = true)
    Set<UUID> findPlayedPairIds(UUID tournamentId, int boardNumber);

    @Query("""
        SELECT DISTINCT tn FROM TournamentNodeEntity tn
        LEFT JOIN FETCH tn.ns pns
        LEFT JOIN FETCH pns.firstPlayer
        LEFT JOIN FETCH pns.secondPlayer
        LEFT JOIN FETCH tn.ew pew
        LEFT JOIN FETCH pew.firstPlayer
        LEFT JOIN FETCH pew.secondPlayer
        LEFT JOIN FETCH tn.boards
        WHERE (pns.firstPlayer.id = :playerId OR pns.secondPlayer.id = :playerId OR pew.firstPlayer.id = :playerId OR pew.secondPlayer.id = :playerId) AND tn.tournamentId = :tournamentId AND tn.round > 0
        ORDER BY tn.round
        """)
    List<TournamentNodeEntity> findByPlayersAndTournament(UUID playerId, UUID tournamentId);

    @Query("""
        SELECT tn FROM TournamentNodeEntity tn
        LEFT JOIN FETCH tn.ns pns
        LEFT JOIN FETCH pns.firstPlayer
        LEFT JOIN FETCH pns.secondPlayer
        LEFT JOIN FETCH tn.ew pew
        LEFT JOIN FETCH pew.firstPlayer
        LEFT JOIN FETCH pew.secondPlayer
        JOIN tn.boards tnb
        WHERE (pns.firstPlayer.id = :playerId OR pns.secondPlayer.id = :playerId OR pew.firstPlayer.id = :playerId OR pew.secondPlayer.id = :playerId) AND tn.tournamentId = :tournamentId AND tnb = :boardNumber
        """)
    Optional<TournamentNodeEntity> findByPlayerTournamentBoardNumber(UUID playerId, UUID tournamentId, int boardNumber);

    @Query(value = "SELECT id FROM tournament_nodes WHERE id = :nodeId FOR UPDATE", nativeQuery = true)
    UUID lockNode(UUID nodeId);

    @Query("""
        SELECT tnb FROM TournamentNodeEntity tn
        JOIN tn.boards tnb
        WHERE tn.id = :nodeId AND NOT EXISTS (
            SELECT skipped.id FROM TournamentNodeBoardEntity skipped
            WHERE skipped.id.nodeId = tn.id AND skipped.id.boardNumber = tnb AND skipped.withdrawn = true
        ) AND NOT EXISTS (
            SELECT tne.id.boardEntryId FROM TournamentNodeEntryEntity tne
            JOIN BoardEntryEntity be ON be.id = tne.id.boardEntryId
            WHERE tne.id.nodeId = tn.id AND be.board.number = tnb AND be.removed = false
                AND be.status = thor.bridge_tournament.core.domain.board.BoardEntryStatus.APPROVED
        )
        ORDER BY tnb
        """)
    List<Integer> findNotPlayedDeals(UUID nodeId);

    @Query("""
        SELECT tn FROM TournamentNodeEntity tn
        LEFT JOIN FETCH tn.ns pns
        LEFT JOIN FETCH pns.firstPlayer
        LEFT JOIN FETCH pns.secondPlayer
        LEFT JOIN FETCH tn.ew pew
        LEFT JOIN FETCH pew.firstPlayer
        LEFT JOIN FETCH pew.secondPlayer
        WHERE (pns.firstPlayer.id = :playerId OR pns.secondPlayer.id = :playerId OR pew.firstPlayer.id = :playerId OR pew.secondPlayer.id = :playerId) AND tn.tournamentId = :tournamentId AND tn.round > 0 AND EXISTS (
            SELECT tnb FROM TournamentNodeEntity pendingNode
            JOIN pendingNode.boards tnb
            WHERE pendingNode.id = tn.id AND NOT EXISTS (
                SELECT skipped.id FROM TournamentNodeBoardEntity skipped
                WHERE skipped.id.nodeId = tn.id AND skipped.id.boardNumber = tnb AND skipped.withdrawn = true
            ) AND NOT EXISTS (
                SELECT tne.id.boardEntryId FROM TournamentNodeEntryEntity tne
                JOIN BoardEntryEntity be ON be.id = tne.id.boardEntryId
                WHERE tne.id.nodeId = tn.id AND be.board.number = tnb AND be.removed = false
                    AND be.status = thor.bridge_tournament.core.domain.board.BoardEntryStatus.APPROVED
            )
        )
        ORDER BY tn.round
        """)
    List<TournamentNodeEntity> findByPlayersTournamentAndNotPlayed(UUID playerId, UUID tournamentId, Pageable pageable);

    @Query("""
        SELECT skipped.id.nodeId, skipped.id.boardNumber FROM TournamentNodeBoardEntity skipped
        WHERE skipped.id.nodeId IN :nodeIds AND skipped.withdrawn = true AND NOT EXISTS (
            SELECT tne.id.boardEntryId FROM TournamentNodeEntryEntity tne
            JOIN BoardEntryEntity be ON be.id = tne.id.boardEntryId
            WHERE tne.id.nodeId = skipped.id.nodeId AND be.board.number = skipped.id.boardNumber
                AND be.removed = false AND be.status = thor.bridge_tournament.core.domain.board.BoardEntryStatus.APPROVED
        ) ORDER BY skipped.id.boardNumber
        """)
    List<Object[]> findWithdrawnUnplayedBoards(List<UUID> nodeIds);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query(value = "UPDATE tournament_node_boards SET withdrawn = true WHERE node_id = :nodeId AND board_number = :boardNumber", nativeQuery = true)
    void withdrawBoard(UUID nodeId, int boardNumber);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query(value = "DELETE FROM tournament_node_boards WHERE node_id = :nodeId AND board_number = :boardNumber", nativeQuery = true)
    void removeBoard(UUID nodeId, int boardNumber);

    @Modifying
    @Transactional
    @Query(value = "INSERT INTO tournament_node_entries(node_id, board_entry_id) VALUES (:nodeId, :boardEntryId) ON CONFLICT DO NOTHING", nativeQuery = true)
    void addEntry(UUID nodeId, UUID boardEntryId);

    @Query(value = "SELECT EXISTS (SELECT 1 FROM tournament_node_entries WHERE node_id = :nodeId AND board_entry_id = :boardEntryId)", nativeQuery = true)
    boolean hasEntry(UUID nodeId, UUID boardEntryId);
}
