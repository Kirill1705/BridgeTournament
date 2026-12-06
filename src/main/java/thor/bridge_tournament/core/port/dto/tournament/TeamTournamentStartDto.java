package thor.bridge_tournament.core.port.dto.tournament;

import java.util.List;

public record TeamTournamentStartDto(List<RelayRound> relay, int unassignedPairs, int unpairedPlayers) {
    public record RelayRound(int round, int steps, List<Table> tables, List<Integer> reserve) {}

    public record Table(int number, Integer firstBoard) {}
}
