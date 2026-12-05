package thor.bridge_tournament.core.port.dto.tournament_result;

import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;

public record TeamBoardProtocolDto(String teamName, Table ownTable, Table teammatesTable, Integer teamPoints) {
    public record Table(PairDto pair, BoardEntryDto entry) {}
}
