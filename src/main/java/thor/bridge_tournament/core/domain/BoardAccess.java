package thor.bridge_tournament.core.domain;

import lombok.RequiredArgsConstructor;
import thor.bridge_tournament.core.domain.tournament.Tournament;
import thor.bridge_tournament.core.exception.BoardDealStateException;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.exception.ResourceNotFoundException;
import thor.bridge_tournament.core.exception.TournamentAccessException;
import thor.bridge_tournament.core.mapping.TournamentMapper;
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.board.BoardHandContextDto;
import thor.bridge_tournament.core.port.output.repository.BoardRepository;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@RequiredArgsConstructor
public class BoardAccess {
    private final CurrentTournamentManager current;
    private final BoardRepository boards;

    public BoardHandContextDto getContext(UUID userId) {
        Optional<UUID> player = current.getCurrentTournamentRepository().getTournamentIdByPlayer(userId);
        Optional<UUID> tournamentId = player.or(() -> current.getCurrentTournamentRepository().getTournamentIdByTd(userId));
        if (tournamentId.isEmpty()) return new BoardHandContextDto(null, null, false);
        Tournament tournament = TournamentMapper.fromDto(current.getTournamentRepository().getById(tournamentId.get()));
        checkParticipant(userId, tournament);
        return new BoardHandContextDto(tournamentId.get(), tournament.getName(), player.isEmpty());
    }

    public Tournament getCurrentTournament(UUID userId, UUID tournamentId, boolean forUpdate) {
        return current.getSelected(userId, tournamentId, forUpdate);
    }

    public Target getById(UUID userId, int boardId, boolean forUpdate) {
        return getById(userId, boardId, forUpdate, true);
    }

    public Target getByIdForSharedClear(UUID userId, int boardId, boolean forUpdate) {
        return getById(userId, boardId, forUpdate, false);
    }

    private Target getById(UUID userId, int boardId, boolean forUpdate, boolean requireEveryTournament) {
        if (boardId <= 0) throw new DomainValidationException("Внутренний ID сдачи должен быть положительным целым числом.");
        List<UUID> tournamentIds = boards.getTournamentIds(boardId);
        var tournaments = new ArrayList<Tournament>();
        for (UUID tournamentId : tournamentIds) {
            Tournament tournament = TournamentMapper.fromDto(forUpdate
                    ? current.getTournamentRepository().getByIdForUpdate(tournamentId)
                    : current.getTournamentRepository().getById(tournamentId));
            if (requireEveryTournament) checkParticipant(userId, tournament);
            tournaments.add(tournament);
        }
        if (!requireEveryTournament && !tournaments.isEmpty() && tournaments.stream().noneMatch(tournament -> participates(userId, tournament))) {
            throw new TournamentAccessException(tournamentIds.getFirst(), TournamentAccessException.Reason.PARTICIPANT_REQUIRED);
        }
        BoardDto board = (forUpdate ? boards.getByIdForUpdate(boardId) : boards.getById(boardId))
                .orElseThrow(() -> new ResourceNotFoundException("Сдача с внутренним ID " + boardId + " не найдена."));
        if (forUpdate && !tournamentIds.equals(boards.getTournamentIds(boardId))) {
            throw new BoardDealStateException(boardId, BoardDealStateException.Reason.TOURNAMENT_LINKS_CHANGED);
        }
        return new Target(board, List.copyOf(tournaments));
    }

    private void checkParticipant(UUID userId, Tournament tournament) {
        if (!participates(userId, tournament)) {
            throw new TournamentAccessException(tournament.getUuid(), TournamentAccessException.Reason.PARTICIPANT_REQUIRED);
        }
    }

    private boolean participates(UUID userId, Tournament tournament) {
        return tournament.getTds().contains(userId)
                || current.getTournamentRepository().getAllPlayerIds(tournament.getUuid()).contains(userId);
    }

    public record Target(BoardDto board, List<Tournament> tournaments) {
        public UUID tournamentId() {
            return tournaments.isEmpty() ? null : tournaments.getFirst().getUuid();
        }
    }
}
