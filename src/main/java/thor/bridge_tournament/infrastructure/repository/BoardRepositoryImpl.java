package thor.bridge_tournament.infrastructure.repository;

import lombok.AllArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.board.DealDto;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import jakarta.persistence.EntityManager;
import thor.bridge_tournament.core.port.output.repository.BoardRepository;
import thor.bridge_tournament.infrastructure.jpa.repository.BoardJpaRepository;
import thor.bridge_tournament.infrastructure.mapping.BoardMapper;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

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
    public Optional<BoardDto> findByTournament(UUID tournamentId, int boardNumber) {
        return repository.findTournamentBoard(tournamentId, boardNumber).map(mapper::toDto);
    }

    @Override
    @Transactional
    public void saveDeals(Map<Integer, DealDto> deals) {
        if (deals.isEmpty()) return;
        entityManager.flush();
        var rows = new java.util.ArrayList<Object[]>();
        deals.forEach((id, deal) -> deal.hands().forEach((side, hand) -> rows.add(new Object[]{id, side, hand})));
        jdbc.batchUpdate("INSERT INTO board_hands(board_id,direction,cards) VALUES (?,?,?) ON CONFLICT (board_id,direction) DO UPDATE SET cards=EXCLUDED.cards", rows);
        entityManager.clear();
    }
}
