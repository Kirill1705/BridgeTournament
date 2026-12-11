package thor.bridge_tournament.core.service;

import lombok.RequiredArgsConstructor;
import thor.bridge_tournament.core.domain.BoardAccess;
import thor.bridge_tournament.core.domain.board.Direction;
import thor.bridge_tournament.core.exception.BoardDealStateException;
import thor.bridge_tournament.core.exception.BoardNotFoundException;
import thor.bridge_tournament.core.port.dto.board.BoardAnalysisRequestDto;
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.input.BoardMinimaxService;
import thor.bridge_tournament.core.port.output.BoardAnalysisCalculator;
import thor.bridge_tournament.core.port.output.TransactionalManager;
import thor.bridge_tournament.core.port.output.repository.BoardRepository;

import java.util.UUID;

@RequiredArgsConstructor
public class BoardMinimaxServiceImpl implements BoardMinimaxService {
    private final BoardAccess access;
    private final BoardRepository boards;
    private final BoardAnalysisCalculator calculations;
    private final TransactionalManager transactions;

    @Override
    public void calculate(UUID userId, UUID tournamentId, int boardNumber) {
        calculate(userId, tournamentId, boardNumber, null);
    }

    @Override
    public void calculate(UUID userId, UUID tournamentId, int boardNumber, UUID jobId) {
        BoardAnalysisRequestDto request = transactions.executeTransactional(() -> {
            access.getCurrentTournament(userId, tournamentId, false);
            BoardDto board = boards.findByTournament(tournamentId, boardNumber).orElseThrow(() -> new BoardNotFoundException(boardNumber));
            return request(userId, tournamentId, board, jobId);
        });
        transactions.afterCommit(() -> calculations.request(request));
    }

    @Override
    public void calculate(UUID userId, int boardId) {
        calculate(userId, boardId, null);
    }

    @Override
    public void calculate(UUID userId, int boardId, UUID jobId) {
        BoardAnalysisRequestDto request = transactions.executeTransactional(() -> {
            BoardAccess.Target target = access.getById(userId, boardId, false);
            return request(userId, target.tournamentId(), target.board(), jobId);
        });
        transactions.afterCommit(() -> calculations.request(request));
    }

    private BoardAnalysisRequestDto request(UUID userId, UUID tournamentId, BoardDto board, UUID jobId) {
        if (board.deal() == null || board.deal().hands().size() != Direction.values().length) {
            throw new BoardDealStateException(board.id(), BoardDealStateException.Reason.COMPLETE_DEAL_REQUIRED);
        }
        return new BoardAnalysisRequestDto(tournamentId, board, userId, jobId);
    }
}
