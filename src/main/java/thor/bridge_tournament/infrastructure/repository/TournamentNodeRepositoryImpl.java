package thor.bridge_tournament.infrastructure.repository;

import lombok.AllArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import thor.bridge_tournament.core.domain.tournament.TournamentNode;
import thor.bridge_tournament.core.domain.board.BoardEntryStatus;
import thor.bridge_tournament.core.domain.movement.ScheduledBoard;
import thor.bridge_tournament.core.domain.movement.ScheduledBoard.Placement;
import thor.bridge_tournament.core.port.output.repository.TournamentNodeRepository;
import thor.bridge_tournament.infrastructure.jpa.repository.TournamentNodeJpaRepository;
import thor.bridge_tournament.infrastructure.mapping.TournamentNodeMapper;

import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.Set;
import java.util.Optional;
import java.util.UUID;

@Repository
@AllArgsConstructor
public class TournamentNodeRepositoryImpl implements TournamentNodeRepository {
    private final TournamentNodeJpaRepository repository;
    private final TournamentNodeMapper mapper;

    @Override
    public List<ScheduledBoard> getSchedule(UUID tournamentId) {
        return repository.getSchedule(tournamentId).stream().map(row -> new ScheduledBoard(
                new Placement((int) row[1], (int) row[2], (int) row[3], (UUID) row[4], (UUID) row[5], (boolean) row[6]),
                (UUID) row[0], (UUID) row[7], (Integer) row[8],
                row[9] == null ? null : BoardEntryStatus.valueOf((String) row[9]), (boolean) row[10],
                List.of((UUID) row[11], (UUID) row[12], (UUID) row[13], (UUID) row[14]))).toList();
    }

    @Override
    public void moveEntry(UUID entryId, UUID fromNodeId, UUID toNodeId) {
        repository.moveEntry(entryId, fromNodeId, toNodeId);
    }

    @Override
    public List<TournamentNode> findByBoardNumber(UUID tournamentId, int boardNumber) {
        return repository.findByBoardNumber(tournamentId, boardNumber).stream().map(mapper::toDto).toList();
    }

    @Override
    public List<TournamentNode> findRecordedMeetings(UUID tournamentId, int boardNumber) {
        return repository.findRecordedMeetings(tournamentId, boardNumber).stream().map(mapper::toDto).toList();
    }

    @Override
    public Set<UUID> findScheduledPlayerIds(UUID tournamentId) {
        return repository.findScheduledPlayerIds(tournamentId);
    }

    @Override
    public List<UUID> findPairsForWithdrawal(UUID tournamentId) {
        return repository.findPairsForWithdrawal(tournamentId);
    }

    @Override
    public List<Integer> findScheduledRounds(UUID tournamentId) {
        return repository.findScheduledRounds(tournamentId);
    }

    @Override
    public Set<UUID> findPlayedPairIds(UUID tournamentId, int boardNumber) {
        return repository.findPlayedPairIds(tournamentId, boardNumber);
    }

    @Override
    @Transactional
    public void addNodes(List<TournamentNode> nodes) {
        repository.saveAll(nodes.stream().map(mapper::toJpa).toList());
    }

    @Override
    @Transactional
    public void addBoards(UUID nodeId, List<Integer> boardNumbers) {
        repository.addBoards(nodeId, boardNumbers.toArray(Integer[]::new));
    }

    @Override
    public boolean hasActiveEntries(UUID tournamentId) {
        return repository.hasActiveEntries(tournamentId);
    }

    @Override
    @Transactional
    public void deleteSchedule(UUID tournamentId) {
        repository.deleteEntryLinks(tournamentId);
        repository.deleteBoardLinks(tournamentId);
        repository.deleteSchedule(tournamentId);
    }

    @Override
    @Transactional
    public TournamentNode saveNode(TournamentNode node) {
        return mapper.toDto(repository.save(mapper.toJpa(node)));
    }

    @Override
    @Transactional
    public void removeBoard(UUID nodeId, int boardNumber) {
        // Delete exactly one link: rewriting the collection would lose other boards' withdrawal flags.
        repository.removeBoard(nodeId, boardNumber);
    }

    @Override
    @Transactional
    public void removeUnplayedBoardsForPair(UUID tournamentId, UUID pairId) {
        repository.removeUnplayedBoardsForPair(tournamentId, pairId);
        repository.deleteEmptyMeetingsForPair(tournamentId, pairId);
    }

    @Override
    public void withdrawBoard(UUID nodeId, int boardNumber) {
        repository.withdrawBoard(nodeId, boardNumber);
    }

    @Override
    public Map<UUID, List<Integer>> findWithdrawnUnplayedBoards(List<UUID> nodeIds) {
        Map<UUID, List<Integer>> result = new HashMap<>();
        if (!nodeIds.isEmpty()) {
            repository.findWithdrawnUnplayedBoards(nodeIds).forEach(row ->
                    result.computeIfAbsent((UUID) row[0], ignored -> new ArrayList<>()).add((Integer) row[1]));
        }
        return result;
    }

    @Override
    public List<TournamentNode> getAllMovementsForPlayer(UUID playerId, UUID tournamentId) {
        return repository.findByPlayersAndTournament(playerId, tournamentId).stream().map(mapper::toDto).toList();
    }

    @Override
    public int getRoundsCount(UUID tournamentId) {
        return repository.getRoundsCount(tournamentId);
    }

    @Override
    public Optional<TournamentNode> findNextNodeForPlayer(UUID playerId, UUID tournamentId) {
        return repository.findByPlayersTournamentAndNotPlayed(playerId, tournamentId, Pageable.ofSize(1)).stream().findAny().map(mapper::toDto);
    }

    @Override
    public Optional<TournamentNode> findNode(UUID playerId, UUID tournamentId, int boardNumber) {
        return repository.findByPlayerTournamentBoardNumber(playerId, tournamentId, boardNumber).map(mapper::toDto);
    }

    @Override
    public void lock(UUID nodeId) {
        repository.lockNode(nodeId);
    }

    @Override
    public List<Integer> getDealsNotPlayed(UUID nodeId) {
        return findUnplayedBoards(List.of(nodeId)).getOrDefault(nodeId, List.of());
    }

    @Override
    public Map<UUID, List<Integer>> findUnplayedBoards(List<UUID> nodeIds) {
        Map<UUID, List<Integer>> result = new HashMap<>();
        if (!nodeIds.isEmpty()) {
            repository.findUnplayedBoards(nodeIds).forEach(row ->
                    result.computeIfAbsent((UUID) row[0], ignored -> new ArrayList<>()).add((Integer) row[1]));
        }
        return result;
    }

    @Override
    @Transactional
    public void addEntry(UUID nodeId, UUID boardEntryId) {
        repository.addEntry(nodeId, boardEntryId);
    }

    @Override
    public boolean hasEntry(UUID nodeId, UUID boardEntryId) {
        return repository.hasEntry(nodeId, boardEntryId);
    }
}
