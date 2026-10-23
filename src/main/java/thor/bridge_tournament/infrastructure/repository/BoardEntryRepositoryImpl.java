package thor.bridge_tournament.infrastructure.repository;

import lombok.AllArgsConstructor;
import jakarta.persistence.EntityManager;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.output.repository.BoardEntryRepository;
import thor.bridge_tournament.infrastructure.jpa.repository.BoardEntryJpaRepository;
import thor.bridge_tournament.infrastructure.mapping.BoardEntryMapper;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
@AllArgsConstructor
public class BoardEntryRepositoryImpl implements BoardEntryRepository {
    private final BoardEntryJpaRepository repository;
    private final BoardEntryMapper mapper;
    private final EntityManager entityManager;
    private final JdbcTemplate jdbc;

    @Override
    @Transactional
    public Optional<BoardEntryDto> findByIdForUpdate(UUID entryId) {
        entityManager.flush();
        return repository.lockEntry(entryId).flatMap(repository::findWithDetails).map(entity -> {
            entityManager.refresh(entity);
            return mapper.toDto(entity);
        });
    }

    @Override
    public Optional<UUID> findTournamentId(UUID entryId) {
        return repository.findTournamentId(entryId);
    }

    @Override
    public void lockStandalone(UUID writerId, int boardId) {
        jdbc.queryForObject("SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(?, 0))",
                Integer.class, "board-entry:" + writerId + ":" + boardId);
    }

    @Override
    @Transactional
    public void softDelete(UUID entryId) {
        repository.findById(entryId).orElseThrow().delete();
    }

    @Override
    public Optional<UUID> getEntryId(UUID writerId, int boardId) {
        return repository.findEntryIdByWriterIdAndBoardId(writerId, boardId);
    }

    @Override
    public Optional<BoardEntryDto> findByMeeting(UUID nodeId, int boardId) {
        return repository.findByMeeting(nodeId, boardId).map(mapper::toDto);
    }

    @Override
    @Transactional
    public UUID save(BoardEntryDto boardEntry) {
        return repository.save(mapper.toJpa(boardEntry)).getId();
    }

    @Override
    public List<BoardEntryDto> findByBoardId(int boardId) {
        return repository.findByBoardId(boardId).stream().map(mapper::toDto).toList();
    }

    @Override
    public List<BoardEntryDto> findByTournamentId(UUID tournamentId) {
        return repository.findByTournamentId(tournamentId).stream().map(mapper::toDto).toList();
    }
}
