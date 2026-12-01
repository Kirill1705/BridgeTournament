package thor.bridge_tournament.infrastructure.jpa.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;
import thor.bridge_tournament.infrastructure.jpa.BoardEntity;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface BoardJpaRepository extends JpaRepository<BoardEntity, Integer> {
    @Override
    @EntityGraph(attributePaths = {"hands", "doubleDummy"})
    Optional<BoardEntity> findById(Integer id);

    @EntityGraph(attributePaths = {"hands", "doubleDummy"})
    @Query("SELECT b FROM BoardEntity b WHERE b.removed = false AND b.id IN (SELECT tb.id.boardId FROM TournamentBoardEntity tb WHERE tb.id.tournamentId = :tournamentId)")
    List<BoardEntity> getAllTournamentBoards(UUID tournamentId);

    @EntityGraph(attributePaths = {"hands", "doubleDummy"})
    @Query("SELECT b FROM BoardEntity b WHERE b.removed = false AND b.number = :number AND b.id IN (SELECT tb.id.boardId FROM TournamentBoardEntity tb WHERE tb.id.tournamentId = :tournamentId)")
    Optional<BoardEntity> findTournamentBoard(UUID tournamentId, int number);

    @Query("SELECT b.id FROM BoardEntity b WHERE b.removed = false AND b.number = :number AND b.id IN (SELECT tb.id.boardId FROM TournamentBoardEntity tb WHERE tb.id.tournamentId = :tournamentId)")
    Optional<Integer> findTournamentBoardId(UUID tournamentId, int number);

    @Query(value = """
            SELECT b.id FROM boards b JOIN tournament_boards tb ON tb.board_id = b.id
            WHERE tb.tournament_id = :tournamentId AND b.number = :number AND b.removed = false
            FOR UPDATE OF b
            """, nativeQuery = true)
    Optional<Integer> findTournamentBoardIdForUpdate(UUID tournamentId, int number);

    @Query(value = "SELECT id FROM boards WHERE id = :id AND removed = false FOR UPDATE", nativeQuery = true)
    Optional<Integer> findIdForUpdate(int id);

    @Modifying
    @Transactional
    @Query(value = "INSERT INTO tournament_boards(tournament_id, board_id) VALUES (:tournamentId, :boardId)", nativeQuery = true)
    void addBoardToTournament(UUID tournamentId, int boardId);

}
