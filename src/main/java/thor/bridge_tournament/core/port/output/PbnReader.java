package thor.bridge_tournament.core.port.output;

import thor.bridge_tournament.core.port.dto.board.DealDto;

import java.util.Map;

public interface PbnReader {
    Map<Integer, DealDto> read(String content);
}
