package thor.bridge_tournament.core;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import thor.bridge_tournament.core.domain.Contract;
import thor.bridge_tournament.core.domain.board.*;
import thor.bridge_tournament.core.domain.board.BoardEntry;
import thor.bridge_tournament.core.domain.tournament.CountType;
import thor.bridge_tournament.core.domain.tournament.BoardCalculator;
import thor.bridge_tournament.core.domain.tournament.TournamentCalculator;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

public class ApprovedBoardResultsTests {
    private final PairDto ns = pair();
    private final PairDto ew = pair();

    @ParameterizedTest
    @EnumSource(CountType.class)
    public void draftCannotChangeBoardScoresOrTournamentRanksEvenIfPassedDirectlyToCalculator(CountType type) {
        BoardEntry approved = entry("pass", null, BoardEntryStatus.APPROVED);
        BoardEntry draft = entry("7NT", Direction.N, BoardEntryStatus.DRAFT);
        BoardCalculator calculator = type.createCalculator();
        assertEquals(calculator.calculate(List.of(approved)), calculator.calculate(List.of(approved, draft)));
        assertTrue(calculator.calculate(List.of(draft)).isEmpty());
        TournamentCalculator ranks = type.createTournamentCalculator();
        assertEquals(ranks.calculate(Map.of(approved, 50d)), ranks.calculate(Map.of(approved, 50d, draft, 1000d)));
    }

    private BoardEntry entry(String contract, Direction declarer, BoardEntryStatus status) {
        return new BoardEntry(UUID.randomUUID(), new Board(1, 1, Direction.N, Vulnerable.NO_ONE), ns, ew,
                new Contract(contract), declarer, null, 0, null, status, 1);
    }

    private PairDto pair() {
        return new PairDto(UUID.randomUUID(), user(), user());
    }

    private UserDto user() {
        return new UserDto(UUID.randomUUID(), null, "Анна", "Иванова", 5d);
    }
}
