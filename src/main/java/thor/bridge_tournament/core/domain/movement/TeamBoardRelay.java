package thor.bridge_tournament.core.domain.movement;

import thor.bridge_tournament.core.domain.tournament.TournamentNode;
import thor.bridge_tournament.core.port.dto.tournament.TeamTournamentStartDto.RelayRound;
import thor.bridge_tournament.core.port.dto.tournament.TeamTournamentStartDto.Table;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

public final class TeamBoardRelay {
    private TeamBoardRelay() {}

    public static List<RelayRound> forSchedule(List<TournamentNode> schedule) {
        return schedule.stream().collect(Collectors.groupingBy(TournamentNode::round)).entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(round -> forRound(round.getKey(), round.getValue())).toList();
    }

    private static RelayRound forRound(int round, List<TournamentNode> meetings) {
        List<TournamentNode> ordered = meetings.stream().sorted(Comparator.comparingInt(TournamentNode::table)).toList();
        List<Integer> boards = ordered.getFirst().boards();
        int steps = Math.max(ordered.size(), boards.size());
        List<Table> tables = new ArrayList<>();
        // Boards and empty slots move in one direction. The reserve represents slots without a physical table.
        for (int index = 0; index < ordered.size(); index++) {
            int position = Math.floorMod(-index, steps);
            Integer firstBoard = position < boards.size() ? boards.get(position) : null;
            tables.add(new Table(ordered.get(index).table() + 1, firstBoard));
        }
        int reserveSize = steps - ordered.size();
        return new RelayRound(round, steps, List.copyOf(tables), List.copyOf(boards.subList(1, 1 + reserveSize)));
    }
}
