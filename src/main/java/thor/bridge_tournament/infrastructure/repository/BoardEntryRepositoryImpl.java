package thor.bridge_tournament.infrastructure.repository;

import lombok.AllArgsConstructor;
import jakarta.persistence.EntityManager;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.board.LastBoardEntryDto;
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
    public Optional<Integer> findBoardId(UUID entryId) {
        return repository.findBoardId(entryId);
    }

    @Override
    public Optional<LastBoardEntryDto> findLastSubmission(UUID userId) {
        return jdbc.query("SELECT * FROM last_board_entries WHERE user_id = ?", (row, index) ->
                new LastBoardEntryDto(row.getObject("board_entry_id", UUID.class), row.getInt("revision"),
                        row.getString("count_type"), row.getDouble("imp_trim_fraction"), row.getBoolean("director_entry")), userId)
                .stream().findFirst();
    }

    @Override
    public void recordSubmission(UUID userId, LastBoardEntryDto submission) {
        entityManager.flush();
        jdbc.update("""
                INSERT INTO last_board_entries(user_id, board_entry_id, revision, count_type, imp_trim_fraction, director_entry)
                VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT (user_id) DO UPDATE SET board_entry_id = EXCLUDED.board_entry_id,
                    revision = EXCLUDED.revision, count_type = EXCLUDED.count_type,
                    imp_trim_fraction = EXCLUDED.imp_trim_fraction, director_entry = EXCLUDED.director_entry
                """, userId, submission.entryId(), submission.revision(), submission.countType(),
                submission.impTrimFraction(), submission.directorEntry());
    }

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
    public void swapApprovedSides(UUID entryId) {
        entityManager.flush();
        int updated = jdbc.update("""
                UPDATE board_entries SET ns = ew, ew = ns, revision = revision + 1, updated_at = CURRENT_TIMESTAMP
                WHERE id = ? AND status = 'APPROVED' AND NOT removed
                """, entryId);
        if (updated != 1) {
            throw new thor.bridge_tournament.core.exception.DomainConflictException("Утверждённый результат уже изменился.");
        }
        jdbc.update("""
                UPDATE last_board_entries SET revision = revision + 1 WHERE board_entry_id = ?
                """, entryId);
        entityManager.clear();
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

    @Override
    public List<BoardEntryDto> findDraftsByTournamentId(UUID tournamentId) {
        return repository.findDraftsByTournamentId(tournamentId).stream().map(mapper::toDto).toList();
    }

    @Override
    public List<BoardEntryDto> findDraftsForPlayer(UUID tournamentId, UUID playerId) {
        return findDraftsForPlayers(tournamentId, List.of(playerId));
    }

    @Override
    public List<BoardEntryDto> findDraftsForPlayers(UUID tournamentId, List<UUID> playerIds) {
        return playerIds.isEmpty() ? List.of()
                : repository.findDraftsForPlayers(tournamentId, playerIds).stream().map(mapper::toDto).toList();
    }
}
