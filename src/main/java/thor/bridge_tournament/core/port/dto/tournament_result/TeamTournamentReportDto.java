package thor.bridge_tournament.core.port.dto.tournament_result;

import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentTeamDto;

import java.util.List;

public record TeamTournamentReportDto(TournamentDto tournament, List<TournamentTeamDto> teams,
                                      List<Standing> standings, List<Match> matches, List<TournamentProtocolDto> protocols) {
    public record Standing(int rank, TournamentTeamDto team, int points) {}

    public record Match(TournamentTeamDto home, TournamentTeamDto away, int homePoints, int awayPoints,
                        List<Board> boards) {
        public boolean hasScoredBoards() {
            return boards.stream().anyMatch(Board::scored);
        }
    }

    public record Board(BoardDto board, BoardEntryDto openRoom, BoardEntryDto closedRoom,
                        Integer homePoints, Integer awayPoints) {
        public boolean scored() {
            return homePoints != null;
        }
    }
}
