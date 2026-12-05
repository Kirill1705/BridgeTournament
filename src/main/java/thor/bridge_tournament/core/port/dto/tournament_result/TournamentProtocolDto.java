package thor.bridge_tournament.core.port.dto.tournament_result;

import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import java.util.Map;

public record TournamentProtocolDto(BoardDto board, Map<BoardEntryDto, Double> protocol, String countType,
                                    TeamBoardProtocolDto teamProtocol) {
    public TournamentProtocolDto(BoardDto board, Map<BoardEntryDto, Double> protocol, String countType) {
        this(board, protocol, countType, null);
    }
}
