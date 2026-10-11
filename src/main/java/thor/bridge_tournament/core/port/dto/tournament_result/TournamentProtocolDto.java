package thor.bridge_tournament.core.port.dto.tournament_result;

import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.board.PairBoardResult;

import java.util.List;
import java.util.Map;

public record TournamentProtocolDto(BoardDto board, Map<BoardEntryDto, Double> protocol, String countType) {
}
