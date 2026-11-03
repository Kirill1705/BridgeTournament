package thor.bridge_tournament.core.port.dto.tournament_result;

import thor.bridge_tournament.core.domain.board.PairSide;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentDto;

import java.util.List;

public record PersonalTournamentResultsDto(TournamentDto tournament, PairDto pair, List<BoardResult> boards,
                                           PairTournamentResultDto result) {
    public PersonalTournamentResultsDto {
        boards = List.copyOf(boards);
    }

    public record BoardResult(BoardEntryDto entry, PairSide side, PairDto opponents, double duplicatePoints) {}
}
