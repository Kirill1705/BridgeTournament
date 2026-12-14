package thor.bridge_tournament.infrastructure.repository;

import lombok.AllArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.board.BoardDetailsDto;

import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import jakarta.persistence.EntityManager;
import thor.bridge_tournament.core.port.output.repository.BoardRepository;
import thor.bridge_tournament.infrastructure.jpa.repository.BoardJpaRepository;
import thor.bridge_tournament.infrastructure.mapping.BoardMapper;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.Set;

@Repository
@AllArgsConstructor
public class BoardRepositoryImpl implements BoardRepository {
    private final BoardJpaRepository repository;
    private final BoardMapper mapper;
    private final JdbcTemplate jdbc;
    private final EntityManager entityManager;

    @Override
    @Transactional
    public int save(BoardDto board) {
        return repository.save(mapper.toJpa(board)).getId();
    }

    @Override
    @Transactional
    public void addBoardToTournament(int boardId, UUID tournamentId) {
        repository.addBoardToTournament(tournamentId, boardId);
    }

    @Override
    public List<BoardDto> getBoardsForTournament(UUID tournamentId) {
        return repository.getAllTournamentBoards(tournamentId).stream().map(mapper::toDto).toList();
    }

    @Override
    public Optional<BoardDto> getById(int id) {
        return repository.findById(id).map(mapper::toDto);
    }

    @Override
    public Optional<BoardDto> getByIdForUpdate(int id) {
        return repository.findIdForUpdate(id).flatMap(repository::findById).map(mapper::toDto);
    }

    @Override
    public List<UUID> getTournamentIds(int boardId) {
        return jdbc.queryForList("SELECT tournament_id FROM tournament_boards WHERE board_id = ? ORDER BY tournament_id", UUID.class, boardId);
    }

    @Override
    public Optional<BoardDto> findByTournament(UUID tournamentId, int boardNumber) {
        return repository.findTournamentBoard(tournamentId, boardNumber).map(mapper::toDto);
    }

    @Override
    public Optional<Integer> findIdByTournament(UUID tournamentId, int boardNumber) {
        return repository.findTournamentBoardId(tournamentId, boardNumber);
    }

    @Override
    public Optional<BoardDto> findByTournamentForUpdate(UUID tournamentId, int boardNumber) {
        return repository.findTournamentBoardIdForUpdate(tournamentId, boardNumber)
                .flatMap(repository::findById).map(mapper::toDto);
    }

    @Override
    @Transactional
    public List<TournamentBoardDetails> lockTournamentBoardDetails(UUID tournamentId) {
        entityManager.flush();
        jdbc.queryForList("""
                SELECT b.id FROM tournament_boards tb JOIN boards b ON b.id = tb.board_id
                WHERE tb.tournament_id = ? AND NOT b.removed
                ORDER BY b.id FOR UPDATE OF b
                """, Integer.class, tournamentId);
        // Check shared links after the board locks, including links committed while waiting for a lock.
        return getTournamentBoardDetails(tournamentId);
    }

    @Override
    public List<TournamentBoardDetails> getTournamentBoardDetails(UUID tournamentId) {
        return jdbc.query("""
                SELECT b.id, b.number, ARRAY(
                    SELECT other.tournament_id FROM tournament_boards other
                    WHERE other.board_id = b.id AND other.tournament_id <> tb.tournament_id
                    ORDER BY other.tournament_id
                ) AS other_tournaments
                FROM tournament_boards tb JOIN boards b ON b.id = tb.board_id
                WHERE tb.tournament_id = ? AND NOT b.removed AND (
                    EXISTS (SELECT 1 FROM board_hands h WHERE h.board_id = b.id)
                    OR EXISTS (SELECT 1 FROM board_double_dummy dd WHERE dd.board_id = b.id)
                )
                ORDER BY b.id
                """, (row, index) -> new TournamentBoardDetails(row.getInt("id"), row.getInt("number"),
                        List.of((UUID[]) row.getArray("other_tournaments").getArray())),
                tournamentId);
    }

    @Override
    @Transactional
    public void saveDetails(Map<Integer, BoardDetailsDto> details) {
        if (details.isEmpty()) return;
        entityManager.flush();
        var hands = new java.util.ArrayList<Object[]>();
        var tricks = new java.util.ArrayList<Object[]>();
        details.forEach((id, data) -> {
            if (data.deal() != null) data.deal().hands().forEach((side, hand) -> hands.add(new Object[]{id, side, hand}));
            if (data.doubleDummy() != null) data.doubleDummy().tricks().forEach((side, value) -> tricks.add(new Object[]{
                    id, side, value.clubs(), value.diamonds(), value.hearts(), value.spades(), value.noTrump()}));
        });
        Map<String, Set<Integer>> parameters = Map.of("boards", details.keySet());
        var named = new NamedParameterJdbcTemplate(jdbc);
        named.update("DELETE FROM board_hands WHERE board_id IN (:boards)", parameters);
        named.update("DELETE FROM board_double_dummy WHERE board_id IN (:boards)", parameters);
        if (!hands.isEmpty()) jdbc.batchUpdate("INSERT INTO board_hands(board_id,direction,cards) VALUES (?,?,?)", hands);
        if (!tricks.isEmpty()) jdbc.batchUpdate("INSERT INTO board_double_dummy(board_id,direction,clubs,diamonds,hearts,spades,no_trump) VALUES (?,?,?,?,?,?,?)", tricks);
        entityManager.clear();
    }
}
