package thor.bridge_tournament.infrastructure.dds;

import thor.bridge_tournament.core.exception.BoardAnalysisException;
import thor.bridge_tournament.core.port.dto.board.BoardAnalysisRequestDto;
import thor.bridge_tournament.core.port.output.BoardAnalysisCalculator;

public class DisabledBoardAnalysisCalculator implements BoardAnalysisCalculator {
    @Override
    public void request(BoardAnalysisRequestDto request) {
        if (request.requestedBy() != null) throw new BoardAnalysisException("Расчёт минимакса отключён в настройках бота.");
    }
}
