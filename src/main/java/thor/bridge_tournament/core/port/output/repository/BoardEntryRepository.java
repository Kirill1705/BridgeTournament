package thor.bridge_tournament.core.port.output.repository;

import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.board.LastBoardEntryDto;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface BoardEntryRepository {
    Optional<LastBoardEntryDto> findLastSubmission(UUID userId);

    void recordSubmission(UUID userId, LastBoardEntryDto submission);

    Optional<Integer> findBoardId(UUID entryId);

    Optional<UUID> getEntryId(UUID writerId, int boardId);

    Optional<BoardEntryDto> findByMeeting(UUID nodeId, int boardId);

    UUID save(BoardEntryDto boardEntry);

    List<BoardEntryDto> findByBoardId(int boardId);

    List<BoardEntryDto> findByTournamentId(UUID tournamentId);
    List<BoardEntryDto> findDraftsByTournamentId(UUID tournamentId);

    List<BoardEntryDto> findDraftsForPlayer(UUID tournamentId, UUID playerId);

    List<BoardEntryDto> findDraftsForPlayers(UUID tournamentId, List<UUID> playerIds);

    Optional<BoardEntryDto> findByIdForUpdate(UUID entryId);

    Optional<UUID> findTournamentId(UUID entryId);

    void lockStandalone(UUID writerId, int boardId);

    void softDelete(UUID entryId);

    void swapApprovedSides(UUID entryId);
}
