package thor.bridge_tournament.infrastructure.jpa.repository;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import thor.bridge_tournament.infrastructure.jpa.BoardEntryEntity;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface BoardEntryJpaRepository extends JpaRepository<BoardEntryEntity, UUID> {
    @Query("SELECT be.board.id FROM BoardEntryEntity be WHERE be.id = :entryId AND be.removed = false")
    Optional<Integer> findBoardId(UUID entryId);

    @Query("SELECT be.id FROM BoardEntryEntity be WHERE be.writer.id = :writerId AND be.board.id = :boardId AND be.ns IS NULL AND be.ew IS NULL AND be.removed = false")
    Optional<UUID> findEntryIdByWriterIdAndBoardId(UUID writerId, int boardId);

    @EntityGraph(attributePaths = {"board.hands", "board.doubleDummy", "writer", "ns.firstPlayer", "ns.secondPlayer", "ew.firstPlayer", "ew.secondPlayer"})
    @Query("""
            SELECT be FROM BoardEntryEntity be
            JOIN TournamentNodeEntryEntity tne ON tne.id.boardEntryId = be.id
            WHERE tne.id.nodeId = :nodeId AND be.board.id = :boardId AND be.removed = false
            """)
    Optional<BoardEntryEntity> findByMeeting(UUID nodeId, int boardId);

    @EntityGraph(attributePaths = {"board.hands", "board.doubleDummy", "writer", "ns.firstPlayer", "ns.secondPlayer", "ew.firstPlayer", "ew.secondPlayer"})
    @Query("SELECT be FROM BoardEntryEntity be WHERE be.board.id = :boardId AND be.status = thor.bridge_tournament.core.domain.board.BoardEntryStatus.APPROVED AND be.removed = false")
    List<BoardEntryEntity> findByBoardId(int boardId);

    @Query(value = """
            SELECT DISTINCT be.id FROM board_entries be
            JOIN tournament_node_entries tne ON tne.board_entry_id = be.id
            JOIN tournament_nodes tn ON tn.id = tne.node_id
            WHERE tn.tournament_id = :tournamentId AND be.removed = false AND be.status = 'APPROVED'
            """, nativeQuery = true)
    List<UUID> findIdsByTournamentId(UUID tournamentId);

    @EntityGraph(attributePaths = {"board.hands", "board.doubleDummy", "writer", "ns.firstPlayer", "ns.secondPlayer", "ew.firstPlayer", "ew.secondPlayer"})
    @Query("""
            SELECT be FROM BoardEntryEntity be WHERE be.id IN (
                SELECT tne.id.boardEntryId FROM TournamentNodeEntryEntity tne
                JOIN TournamentNodeEntity tn ON tn.id = tne.id.nodeId
                WHERE tn.tournamentId = :tournamentId
            ) AND be.removed = false AND be.status = thor.bridge_tournament.core.domain.board.BoardEntryStatus.APPROVED
            """)
    List<BoardEntryEntity> findByTournamentId(UUID tournamentId);

    @EntityGraph(attributePaths = {"board.hands", "board.doubleDummy", "writer", "ns.firstPlayer", "ns.secondPlayer", "ew.firstPlayer", "ew.secondPlayer"})
    @Query("""
            SELECT be FROM BoardEntryEntity be WHERE be.id IN (
                SELECT tne.id.boardEntryId FROM TournamentNodeEntryEntity tne
                JOIN TournamentNodeEntity tn ON tn.id = tne.id.nodeId
                WHERE tn.tournamentId = :tournamentId
            ) AND be.removed = false AND be.status = thor.bridge_tournament.core.domain.board.BoardEntryStatus.DRAFT
            """)
    List<BoardEntryEntity> findDraftsByTournamentId(UUID tournamentId);

    @EntityGraph(attributePaths = {"board.hands", "board.doubleDummy", "writer", "ns.firstPlayer", "ns.secondPlayer", "ew.firstPlayer", "ew.secondPlayer"})
    @Query("""
            SELECT be FROM BoardEntryEntity be WHERE be.id IN (
                SELECT tne.id.boardEntryId FROM TournamentNodeEntryEntity tne
                JOIN TournamentNodeEntity tn ON tn.id = tne.id.nodeId
                WHERE tn.tournamentId = :tournamentId
            ) AND be.removed = false AND be.status = thor.bridge_tournament.core.domain.board.BoardEntryStatus.DRAFT
              AND (be.ns.firstPlayer.id IN :playerIds OR be.ns.secondPlayer.id IN :playerIds
                OR be.ew.firstPlayer.id IN :playerIds OR be.ew.secondPlayer.id IN :playerIds)
            """)
    List<BoardEntryEntity> findDraftsForPlayers(UUID tournamentId, List<UUID> playerIds);

    @Override
    @EntityGraph(attributePaths = {"board.hands", "board.doubleDummy", "writer", "ns.firstPlayer", "ns.secondPlayer", "ew.firstPlayer", "ew.secondPlayer"})
    List<BoardEntryEntity> findAllById(Iterable<UUID> ids);

    @Query(value = "SELECT id FROM board_entries WHERE id = :entryId AND removed = false FOR UPDATE", nativeQuery = true)
    Optional<UUID> lockEntry(UUID entryId);

    @EntityGraph(attributePaths = {"board.hands", "board.doubleDummy", "writer", "ns.firstPlayer", "ns.secondPlayer", "ew.firstPlayer", "ew.secondPlayer"})
    @Query("SELECT be FROM BoardEntryEntity be WHERE be.id = :entryId AND be.removed = false")
    Optional<BoardEntryEntity> findWithDetails(UUID entryId);

    @Query(value = """
            SELECT DISTINCT tn.tournament_id FROM tournament_nodes tn
            JOIN tournament_node_entries tne ON tne.node_id = tn.id WHERE tne.board_entry_id = :entryId
            """, nativeQuery = true)
    Optional<UUID> findTournamentId(UUID entryId);
}
