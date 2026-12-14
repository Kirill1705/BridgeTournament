package thor.bridge_tournament.core.port.output.repository;

import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.board.BoardDetailsDto;
import java.util.Map;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface BoardRepository {
    int save(BoardDto board);

    void addBoardToTournament(int boardId, UUID tournamentId);

    List<BoardDto> getBoardsForTournament(UUID tournamentId);

    Optional<BoardDto> getById(int id);

    Optional<BoardDto> getByIdForUpdate(int id);

    List<UUID> getTournamentIds(int boardId);

    Optional<BoardDto> findByTournament(UUID tournamentId, int boardNumber);

    Optional<Integer> findIdByTournament(UUID tournamentId, int boardNumber);

    Optional<BoardDto> findByTournamentForUpdate(UUID tournamentId, int boardNumber);

    List<TournamentBoardDetails> getTournamentBoardDetails(UUID tournamentId);

    List<TournamentBoardDetails> lockTournamentBoardDetails(UUID tournamentId);

    void saveDetails(Map<Integer, BoardDetailsDto> details);

    record TournamentBoardDetails(int boardId, int boardNumber, List<UUID> otherTournamentIds) {
    }
}
