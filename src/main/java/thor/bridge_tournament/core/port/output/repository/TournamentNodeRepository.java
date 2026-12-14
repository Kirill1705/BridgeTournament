package thor.bridge_tournament.core.port.output.repository;

import thor.bridge_tournament.core.domain.tournament.TournamentNode;
import thor.bridge_tournament.core.domain.movement.ScheduledBoard;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Optional;
import java.util.UUID;

public interface TournamentNodeRepository {
    List<ScheduledBoard> getSchedule(UUID tournamentId);

    void moveEntry(UUID entryId, UUID fromNodeId, UUID toNodeId);

    List<TournamentNode> findByBoardNumber(UUID tournamentId, int boardNumber);

    List<TournamentNode> findRecordedMeetings(UUID tournamentId, int boardNumber);

    Set<UUID> findScheduledPlayerIds(UUID tournamentId);

    List<UUID> findPairsForWithdrawal(UUID tournamentId);

    List<Integer> findScheduledRounds(UUID tournamentId);

    Set<UUID> findPlayedPairIds(UUID tournamentId, int boardNumber);

    void addNodes(List<TournamentNode> nodes);

    void addBoards(UUID nodeId, List<Integer> boardNumbers);

    boolean hasActiveEntries(UUID tournamentId);

    void deleteSchedule(UUID tournamentId);

    TournamentNode saveNode(TournamentNode node);

    void removeBoard(UUID nodeId, int boardNumber);

    void removeUnplayedBoardsForPair(UUID tournamentId, UUID pairId);

    void withdrawBoard(UUID nodeId, int boardNumber);

    Map<UUID, List<Integer>> findWithdrawnUnplayedBoards(List<UUID> nodeIds);

    List<TournamentNode> getAllMovementsForPlayer(UUID playerId, UUID tournamentId);

    int getRoundsCount(UUID tournamentId);

    Optional<TournamentNode> findNextNodeForPlayer(UUID playerId, UUID tournamentId);

    Optional<TournamentNode> findNode(UUID playerId, UUID tournamentId, int boardNumber);

    void lock(UUID nodeId);

    List<Integer> getDealsNotPlayed(UUID nodeId);

    Map<UUID, List<Integer>> findUnplayedBoards(List<UUID> nodeIds);

    void addEntry(UUID nodeId, UUID boardEntryId);

    boolean hasEntry(UUID nodeId, UUID boardEntryId);
}
