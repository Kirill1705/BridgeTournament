package thor.bridge_tournament.infrastructure.dds;

import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.board.DealDto;
import thor.bridge_tournament.core.port.dto.board.DoubleDummyDto;
import thor.bridge_tournament.core.port.dto.board.OpeningLeadsDto;

public interface DoubleDummySolver {
    DoubleDummyDto calculate(DealDto deal);

    OpeningLeadsDto openingLeads(BoardEntryDto entry);
}
