package thor.bridge_tournament.core;

import org.junit.jupiter.api.Test;
import thor.bridge_tournament.core.domain.Contract;
import thor.bridge_tournament.core.domain.board.*;
import thor.bridge_tournament.core.domain.board.BoardEntry;
import thor.bridge_tournament.core.domain.tournament.*;
import thor.bridge_tournament.core.domain.tournament.BoardCalculator;
import thor.bridge_tournament.core.domain.tournament.PairWithResult;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

public class TournamentCalculationTests {
    private final PairDto ns = new PairDto(UUID.randomUUID(), null, null);
    private final PairDto ew = new PairDto(UUID.randomUUID(), null, null);

    @Test
    public void generatesPositiveBoardNumbersAndSkipsExistingBoards() {
        Tournament tournament = new Tournament(UUID.randomUUID(), 4, 2, CountType.MEDIAN_IMPS, "Test", true);
        assertEquals(List.of(1, 2, 3, 4), tournament.generateBoards(Set.of()).stream().map(Board::getNumber).toList());
        assertEquals(List.of(2, 4), tournament.generateBoards(Set.of(1, 3)).stream().map(Board::getNumber).toList());
        assertTrue(tournament.generateBoards(Set.of(1, 2, 3, 4)).isEmpty());
    }

    @Test
    public void ranksHighestImpTotalFirst() {
        List<PairWithResult> result = new ImpTournamentCalculator().calculate(Map.of(entry("4S", 0), 10d));
        assertEquals(List.of(10d, -10d), result.stream().map(PairWithResult::result).toList());
        assertEquals(ns, result.getFirst().pair());
    }

    @Test
    public void ranksHighestMpAverageFirst() {
        List<PairWithResult> result = new MpTournamentCalculator().calculate(Map.of(entry("4S", 0), 70d));
        assertEquals(List.of(70d, 30d), result.stream().map(PairWithResult::result).toList());
        assertEquals(ns, result.getFirst().pair());
    }

    @Test
    public void mpComparesScoresAndSplitsMatchpointsForTies() {
        BoardEntry low = entry("1C", 0);
        BoardEntry high = entry("4S", 0);
        BoardEntry equalHigh = entry("4S", 0);
        BoardCalculator calculator = CountType.MP.createCalculator();
        Map<BoardEntry, Double> results = calculator.calculate(List.of(low, high, equalHigh));
        assertEquals(0d, results.get(low));
        assertEquals(75d, results.get(high));
        assertEquals(75d, results.get(equalHigh));
        assertEquals(results, calculator.calculate(List.of(equalHigh, low, high)));
    }

    @Test
    public void mpCalculatesEachBoardSeparatelyAndUsesNeutralScoreForOneResult() {
        BoardEntry low = entry("1C", 0);
        BoardEntry high = entry("4S", 0);
        var otherBoard = new BoardEntry(UUID.randomUUID(), new Board(2, 2, Direction.E, Vulnerable.NS),
                ns, ew, new Contract("7NT"), Direction.N, null, 0, null);
        Map<BoardEntry, Double> results = CountType.MP.createCalculator().calculate(List.of(low, high, otherBoard));
        assertEquals(0d, results.get(low));
        assertEquals(100d, results.get(high));
        assertEquals(50d, results.get(otherBoard));
        assertTrue(CountType.MP.createCalculator().calculate(List.of()).isEmpty());
    }

    @Test
    public void trimsExtremePointsInsteadOfExtremeOvertricks() {
        BoardEntry partScore = entry("1C", 0);
        BoardEntry slam = entry("7NT", 0);
        BoardEntry game = entry("4S", 1);
        List<BoardEntry> entries = List.of(partScore, slam, game, entry("4S", 1), entry("4S", 1));
        var calculator = new MedianImpsCalculator(.2, ImpTranslationScale.createDefault());
        Map<BoardEntry, Double> results = calculator.calculate(entries);
        assertEquals(0d, results.get(game));
        assertEquals(-9d, results.get(partScore));
        assertEquals(14d, results.get(slam));
        assertEquals(results, calculator.calculate(entries.reversed()));
    }

    @Test
    public void trimsTheExactNumberOfRowsForWholePercentageBoundaries() {
        List<BoardEntry> entries = IntStream.range(0, 100).mapToObj(index -> {
            if (index < 29) return entry("pass", 0);
            if (index < 71) return entry("1C", 0);
            return entry("7NT", 0);
        }).toList();
        Map<BoardEntry, Double> scores = CountType.MEDIAN_IMPS.createCalculator(0.29).calculate(entries);
        assertEquals(100, scores.size());
        assertEquals(0d, scores.get(entries.get(29)));
    }

    private BoardEntry entry(String contract, int result) {
        return new BoardEntry(UUID.randomUUID(), new Board(1, 1, Direction.N, Vulnerable.NO_ONE),
                ns, ew, new Contract(contract), Direction.N, null, result, null);
    }
}
