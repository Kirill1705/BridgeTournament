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
        SELECT tn.id, tnb.board_number, tn.round, tn."table", tn.ns, tn.ew, tn.team_movement,
               be.id, be.revision, be.status, tnb.withdrawn,
               ns.first_player_id, ns.second_player_id, ew.first_player_id, ew.second_player_id
        FROM tournament_nodes tn
        JOIN tournament_node_boards tnb ON tnb.node_id = tn.id
        JOIN pairs ns ON ns.id = tn.ns
        JOIN pairs ew ON ew.id = tn.ew
        LEFT JOIN LATERAL (
            SELECT e.id, e.revision, e.status
            FROM tournament_node_entries tne
            JOIN board_entries e ON e.id = tne.board_entry_id
            JOIN boards b ON b.id = e.board_id
            WHERE tne.node_id = tn.id AND NOT e.removed AND b.number = tnb.board_number
            ORDER BY e.status = 'APPROVED' DESC, e.id
            LIMIT 1
        ) be ON true
        WHERE tn.tournament_id = :tournamentId AND (tn.round > 0 OR be.id IS NOT NULL)
        ORDER BY tn.round, tn."table", tn.id, tnb.board_number
        """, nativeQuery = true)
    List<Object[]> getSchedule(UUID tournamentId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
        INSERT INTO tournament_node_boards (node_id, board_number)
        SELECT :nodeId, unnest(CAST(:boardNumbers AS integer[]))
        """, nativeQuery = true)
    void addBoards(UUID nodeId, Integer[] boardNumbers);

    @Modifying(flushAutomatically = true)
    @Query(value = """
        UPDATE tournament_node_entries SET node_id = :toNodeId
        WHERE node_id = :fromNodeId AND board_entry_id = :entryId
        """, nativeQuery = true)
    void moveEntry(UUID entryId, UUID fromNodeId, UUID toNodeId);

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

    @Query("SELECT coalesce(max(tn.round), 0) FROM TournamentNodeEntity tn WHERE tn.tournamentId = :tournamentId AND tn.boards IS NOT EMPTY")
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
            AND EXISTS (SELECT 1 FROM tournament_node_boards tnb WHERE tnb.node_id = tn.id)
        """, nativeQuery = true)
    Set<UUID> findScheduledPlayerIds(UUID tournamentId);

    @Query(value = """
        SELECT DISTINCT participant.pair_id FROM tournament_nodes tn
        CROSS JOIN LATERAL (VALUES (tn.ns), (tn.ew)) AS participant(pair_id)
        WHERE tn.tournament_id = :tournamentId AND participant.pair_id IS NOT NULL AND (
            (tn.round > 0 AND EXISTS (SELECT 1 FROM tournament_node_boards tnb WHERE tnb.node_id = tn.id))
            OR EXISTS (SELECT 1 FROM tournament_node_entries tne JOIN board_entries be ON be.id = tne.board_entry_id
                       WHERE tne.node_id = tn.id AND NOT be.removed)
        )
        """, nativeQuery = true)
    List<UUID> findPairsForWithdrawal(UUID tournamentId);

    @Query("SELECT DISTINCT tn.round FROM TournamentNodeEntity tn WHERE tn.tournamentId = :tournamentId"
            + " AND tn.round > 0 AND tn.boards IS NOT EMPTY ORDER BY tn.round")
    List<Integer> findScheduledRounds(UUID tournamentId);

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
        WHERE (pns.firstPlayer.id = :playerId OR pns.secondPlayer.id = :playerId OR pew.firstPlayer.id = :playerId OR pew.secondPlayer.id = :playerId) AND tn.tournamentId = :tournamentId AND tn.round > 0 AND tn.boards IS NOT EMPTY
        ORDER BY tn.round, tn.table, tn.id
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
        SELECT tn.id, tnb FROM TournamentNodeEntity tn
        JOIN tn.boards tnb
        WHERE tn.id IN :nodeIds AND NOT EXISTS (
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
    List<Object[]> findUnplayedBoards(List<UUID> nodeIds);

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

    @Modifying(flushAutomatically = true)
    @Query(value = """
        DELETE FROM tournament_node_boards tnb
        USING tournament_nodes tn
        WHERE tn.id = tnb.node_id AND tn.tournament_id = :tournamentId AND tn.round > 0
            AND (tn.ns = :pairId OR tn.ew = :pairId)
            AND NOT EXISTS (
                SELECT 1 FROM tournament_node_entries tne
                JOIN board_entries be ON be.id = tne.board_entry_id
                JOIN boards b ON b.id = be.board_id
                WHERE tne.node_id = tn.id AND NOT be.removed AND b.number = tnb.board_number
            )
        """, nativeQuery = true)
    void removeUnplayedBoardsForPair(UUID tournamentId, UUID pairId);

    @Modifying(clearAutomatically = true)
    @Query(value = """
        DELETE FROM tournament_nodes tn
        WHERE tn.tournament_id = :tournamentId AND tn.round > 0 AND (tn.ns = :pairId OR tn.ew = :pairId)
            AND NOT EXISTS (SELECT 1 FROM tournament_node_boards tnb WHERE tnb.node_id = tn.id)
            AND NOT EXISTS (SELECT 1 FROM tournament_node_entries tne WHERE tne.node_id = tn.id)
        """, nativeQuery = true)
    void deleteEmptyMeetingsForPair(UUID tournamentId, UUID pairId);

    @Modifying
    @Transactional
    @Query(value = "INSERT INTO tournament_node_entries(node_id, board_entry_id) VALUES (:nodeId, :boardEntryId) ON CONFLICT DO NOTHING", nativeQuery = true)
    void addEntry(UUID nodeId, UUID boardEntryId);

    @Query(value = "SELECT EXISTS (SELECT 1 FROM tournament_node_entries WHERE node_id = :nodeId AND board_entry_id = :boardEntryId)", nativeQuery = true)
    boolean hasEntry(UUID nodeId, UUID boardEntryId);
}
