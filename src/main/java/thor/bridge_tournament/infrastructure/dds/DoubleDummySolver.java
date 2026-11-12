package thor.bridge_tournament.infrastructure.dds;

import thor.bridge_tournament.core.port.dto.board.DealDto;
import thor.bridge_tournament.core.port.dto.board.DoubleDummyDto;

@FunctionalInterface
public interface DoubleDummySolver {
    DoubleDummyDto calculate(DealDto deal);
}
