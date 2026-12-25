package thor.bridge_tournament.infrastructure.dds;

import thor.bridge_tournament.core.exception.BoardAnalysisException;
import thor.bridge_tournament.core.port.dto.board.BoardAnalysisRequestDto;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.board.OpeningLeadsDto;
import thor.bridge_tournament.core.port.output.BoardAnalysisCalculator;

import java.util.concurrent.CompletableFuture;

public class DisabledBoardAnalysisCalculator implements BoardAnalysisCalculator {
    @Override
    public CompletableFuture<OpeningLeadsDto> openingLeads(BoardEntryDto entry) {
        return CompletableFuture.failedFuture(new BoardAnalysisException("Расчёт атак отключён на сервере."));
    }

    @Override
    public void request(BoardAnalysisRequestDto request) {
        if (request.requestedBy() != null) throw new BoardAnalysisException("Расчёт минимакса отключён в настройках бота.");
    }
}
