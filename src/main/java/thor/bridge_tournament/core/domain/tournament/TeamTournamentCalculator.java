package thor.bridge_tournament.core.domain.tournament;

import thor.bridge_tournament.core.domain.board.BoardEntryStatus;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentTeamDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TeamTournamentReportDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TeamTournamentReportDto.Board;
import thor.bridge_tournament.core.port.dto.tournament_result.TeamTournamentReportDto.Match;
import thor.bridge_tournament.core.port.dto.tournament_result.TeamTournamentReportDto.Standing;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentProtocolDto;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

public class TeamTournamentCalculator {
    private final ImpTranslationScale impScale = ImpTranslationScale.createDefault();

    public TeamTournamentReportDto calculate(TournamentDto tournament, List<TournamentTeamDto> teams,
                                             List<TournamentProtocolDto> protocols) {
        CountType countType = CountType.valueOf(tournament.countType());
        List<Match> matches = matches(teams, protocols, countType);
        return new TeamTournamentReportDto(tournament, teams, standings(matches, countType), matches, protocols);
    }

    public List<Match> matches(List<TournamentTeamDto> teams, List<TournamentProtocolDto> protocols, CountType countType) {
        Map<UUID, TournamentTeamDto> byPair = new HashMap<>();
        for (TournamentTeamDto team : teams) {
            byPair.put(team.firstPair().id(), team);
            byPair.put(team.secondPair().id(), team);
        }
        Map<Opponents, List<Board>> matches = new LinkedHashMap<>();
        for (TournamentProtocolDto protocol : protocols) {
            Map<Opponents, List<BoardEntryDto>> entries = new LinkedHashMap<>();
            for (BoardEntryDto entry : protocol.protocol().keySet()) {
                if (entry.status() != BoardEntryStatus.APPROVED || entry.ns() == null || entry.ew() == null) {
                    continue;
                }
                TournamentTeamDto ns = byPair.get(entry.ns().id());
                TournamentTeamDto ew = byPair.get(entry.ew().id());
                if (ns != null && ew != null && !ns.id().equals(ew.id())) {
                    entries.computeIfAbsent(Opponents.of(ns, ew), key -> new ArrayList<>()).add(entry);
                }
            }
            entries.forEach((opponents, rows) -> matches.computeIfAbsent(opponents, key -> new ArrayList<>())
                    .add(scoreBoard(protocol, opponents, rows, countType)));
        }
        return matches.entrySet().stream()
                .map(item -> scoreMatch(item.getKey(), item.getValue())).toList();
    }

    private Board scoreBoard(TournamentProtocolDto protocol, Opponents opponents, List<BoardEntryDto> rows, CountType countType) {
        BoardEntryDto open = uniqueTable(rows, opponents.home());
        BoardEntryDto closed = uniqueTable(rows, opponents.away());
        if (open == null || closed == null || open.ns().id().equals(closed.ew().id())
                || open.ew().id().equals(closed.ns().id())) {
            return new Board(protocol.board(), open, closed, null, null);
        }
        int difference = open.points() - closed.points();
        if (countType == CountType.MP) {
            int sign = Integer.signum(difference);
            return new Board(protocol.board(), open, closed, 1 + sign, 1 - sign);
        }
        int imps = impScale.translate(Math.abs(difference));
        return new Board(protocol.board(), open, closed, difference > 0 ? imps : 0, difference < 0 ? imps : 0);
    }

    private BoardEntryDto uniqueTable(List<BoardEntryDto> rows, TournamentTeamDto nsTeam) {
        List<BoardEntryDto> sameSide = rows.stream().filter(row -> row.ns().id().equals(nsTeam.firstPair().id())
                || row.ns().id().equals(nsTeam.secondPair().id())).toList();
        return sameSide.size() == 1 ? sameSide.getFirst() : null;
    }

    private Match scoreMatch(Opponents opponents, List<Board> boards) {
        int homePoints = 0;
        int awayPoints = 0;
        for (Board board : boards) {
            if (board.scored()) {
                homePoints += board.homePoints();
                awayPoints += board.awayPoints();
            }
        }
        return new Match(opponents.home(), opponents.away(), homePoints, awayPoints, List.copyOf(boards));
    }

    private List<Standing> standings(List<Match> matches, CountType countType) {
        Map<TournamentTeamDto, Integer> totals = new HashMap<>();
        for (Match match : matches) {
            if (!match.hasScoredBoards()) {
                continue;
            }
            int home = match.homePoints();
            int away = match.awayPoints();
            totals.merge(match.home(), countType == CountType.MP ? home : home - away, Integer::sum);
            totals.merge(match.away(), countType == CountType.MP ? away : away - home, Integer::sum);
        }
        List<Map.Entry<TournamentTeamDto, Integer>> ordered = totals.entrySet().stream()
                .sorted(Map.Entry.<TournamentTeamDto, Integer>comparingByValue().reversed()
                        .thenComparing(entry -> entry.getKey().name(), String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(entry -> entry.getKey().id())).toList();
        List<Standing> standings = new ArrayList<>();
        for (Map.Entry<TournamentTeamDto, Integer> entry : ordered) {
            Standing previous = standings.isEmpty() ? null : standings.getLast();
            int rank = previous != null && previous.points() == entry.getValue() ? previous.rank() : standings.size() + 1;
            standings.add(new Standing(rank, entry.getKey(), entry.getValue()));
        }
        return List.copyOf(standings);
    }

    private record Opponents(TournamentTeamDto home, TournamentTeamDto away) {
        private static Opponents of(TournamentTeamDto ns, TournamentTeamDto ew) {
            return ns.id().compareTo(ew.id()) < 0 ? new Opponents(ns, ew) : new Opponents(ew, ns);
        }
    }
}
