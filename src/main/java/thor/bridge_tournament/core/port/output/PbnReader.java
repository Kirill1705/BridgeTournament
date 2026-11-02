package thor.bridge_tournament.core.port.output;

import thor.bridge_tournament.core.port.dto.board.BoardDetailsDto;

import java.util.Map;

public interface PbnReader {
    Map<Integer, BoardDetailsDto> read(String content);
}
