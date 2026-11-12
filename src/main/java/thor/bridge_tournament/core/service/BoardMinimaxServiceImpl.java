package thor.bridge_tournament.core.service;

import lombok.RequiredArgsConstructor;
import thor.bridge_tournament.core.domain.BoardAccess;
import thor.bridge_tournament.core.domain.board.Direction;
import thor.bridge_tournament.core.exception.BoardNotFoundException;
import thor.bridge_tournament.core.exception.DomainValidationException;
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
        BoardAnalysisRequestDto request = transactions.executeTransactional(() -> {
            access.getCurrentTournament(userId, tournamentId, false);
            BoardDto board = boards.findByTournament(tournamentId, boardNumber).orElseThrow(() -> new BoardNotFoundException(boardNumber));
            return request(userId, tournamentId, board);
        });
        calculations.request(request);
    }

    @Override
    public void calculate(UUID userId, int boardId) {
        BoardAnalysisRequestDto request = transactions.executeTransactional(() -> {
            BoardAccess.Target target = access.getById(userId, boardId, false);
            return request(userId, target.tournamentId(), target.board());
        });
        calculations.request(request);
    }

    private BoardAnalysisRequestDto request(UUID userId, UUID tournamentId, BoardDto board) {
        if (board.deal() == null || board.deal().hands().size() != Direction.values().length) {
            throw new DomainValidationException("Для расчёта минимакса нужен полный расклад: заполните все четыре руки.");
        }
        return new BoardAnalysisRequestDto(tournamentId, board, userId);
    }
}
