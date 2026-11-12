package thor.bridge_tournament.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.EnumSource;
import thor.bridge_tournament.core.domain.Contract;
import thor.bridge_tournament.core.domain.board.Board;
import thor.bridge_tournament.core.domain.board.BoardEntry;
import thor.bridge_tournament.core.domain.board.Direction;
import thor.bridge_tournament.core.domain.board.Deal;
import thor.bridge_tournament.core.domain.card.Hand;
import thor.bridge_tournament.core.domain.card.Card;
import thor.bridge_tournament.core.mapping.DealMapper;
import thor.bridge_tournament.core.domain.board.Vulnerable;
import thor.bridge_tournament.core.exception.DomainValidationException;

import java.util.UUID;
import java.util.Map;
import java.util.EnumMap;

import static org.junit.jupiter.api.Assertions.*;

public class BoardDomainTests {
    @Test
    public void partialDealRequiresThirteenCardsPerHandAndNoDuplicatesAcrossKnownHands() {
        Hand north = Hand.fromPbn("AT64..J9854.KQJ6");
        var deal = new Deal(Map.of(Direction.N, north));
        assertSame(deal, deal.completeMissingHand());
        assertEquals(deal, DealMapper.fromDto(DealMapper.toDto(deal)));
        assertEquals(deal, deal.withHand(Direction.N, north));
        assertThrows(DomainValidationException.class, () -> deal.withHand(Direction.E, north));
        assertThrows(DomainValidationException.class, () -> new Deal(Map.of()));
        assertThrows(DomainValidationException.class, () -> Hand.fromPbn("AT64..J9854.KQJ"));
        assertThrows(DomainValidationException.class, () -> Hand.fromPbn("AAT64..J9854.KQJ"));
        var board = new Board(1, 1, Direction.N, Vulnerable.NO_ONE, deal);
        var unknownLeader = new BoardEntry(UUID.randomUUID(), board, null, null,
                new Contract("4S"), Direction.N, new Card("cA"), 0, null);
        assertDoesNotThrow(unknownLeader::validateLead);
        var knownElsewhere = new BoardEntry(UUID.randomUUID(), board, null, null,
                new Contract("4S"), Direction.N, new Card("sA"), 0, null);
        assertThrows(DomainValidationException.class, knownElsewhere::validateLead);
        var knownLeader = new BoardEntry(UUID.randomUUID(), board, null, null,
                new Contract("4S"), Direction.W, new Card("cA"), 0, null);
        assertThrows(DomainValidationException.class, knownLeader::validateLead);
    }

    @ParameterizedTest
    @EnumSource(Direction.class)
    public void exactlyThreeHandsRestoreTheRemainingThirteenCardsForAnyMissingDirection(Direction missing) {
        Map<Direction, Hand> full = Map.of(Direction.N, Hand.fromPbn("AKQJT98765432..."),
                Direction.E, Hand.fromPbn(".AKQJT98765432.."), Direction.S, Hand.fromPbn("..AKQJT98765432."),
                Direction.W, Hand.fromPbn("...AKQJT98765432"));
        var hands = new EnumMap<Direction, Hand>(Direction.class);
        hands.putAll(full);
        hands.remove(missing);
        var partial = new Deal(hands);
        Deal completed = partial.completeMissingHand();
        assertEquals(full, completed.hands());
        assertEquals(3, partial.hands().size());
        assertSame(completed, completed.completeMissingHand());
        hands.remove(hands.keySet().iterator().next());
        var twoHands = new Deal(hands);
        assertSame(twoHands, twoHands.completeMissingHand());
    }
    @ParameterizedTest
    @CsvSource({
            "1,N,NO_ONE", "2,E,NS", "3,S,EW", "4,W,ALL",
            "5,N,NS", "6,E,EW", "7,S,ALL", "8,W,NO_ONE",
            "9,N,EW", "10,E,ALL", "11,S,NO_ONE", "12,W,NS",
            "13,N,ALL", "14,E,NO_ONE", "15,S,NS", "16,W,EW"
    })
    public void standardDealerAndVulnerabilityCycleRepeatsEverySixteenBoards(int number, Direction dealer, Vulnerable vulnerable) {
        for (int offset : new int[]{0, 16, 32}) {
            var board = new Board(number + offset);
            assertEquals(dealer, board.getDealer());
            assertEquals(vulnerable, board.getVulnerable());
        }
    }

    @ParameterizedTest
    @CsvSource({
            "1NT,0,NO_ONE,90", "2S,1,NO_ONE,140", "3NT,0,NO_ONE,400",
            "4S,0,NO_ONE,420", "4S,0,ALL,620", "5D,0,ALL,600",
            "6NT,0,ALL,1440", "7NT,0,NO_ONE,1520",
            "2HX,0,NO_ONE,470", "2HXX,1,NO_ONE,840", "4SX,1,ALL,990",
            "4S,-2,NO_ONE,-100", "4S,-2,ALL,-200",
            "4SX,-1,NO_ONE,-100", "4SX,-2,NO_ONE,-300", "4SX,-3,NO_ONE,-500", "4SX,-4,NO_ONE,-800",
            "4SX,-1,ALL,-200", "4SX,-2,ALL,-500", "4SX,-3,ALL,-800",
            "4SXX,-4,NO_ONE,-1600", "4SXX,-3,ALL,-1600"
    })
    public void calculatesContractOvertricksSlamsAndPenaltiesFromNorthSouthPerspective(String contract, int result,
                                                                               Vulnerable vulnerable, int points) {
        var board = new Board(1, 1, Direction.N, vulnerable);
        assertEquals(points, entry(board, contract, Direction.N, result).getPoints());
        assertEquals(points, entry(board, contract, Direction.S, result).getPoints());
        assertEquals(-points, entry(board, contract, Direction.E, result).getPoints());
        assertEquals(-points, entry(board, contract, Direction.W, result).getPoints());
    }

    @Test
    public void vulnerabilityDependsOnDeclarersSideAndPassNeedsNoDeclarer() {
        var board = new Board(1, 1, Direction.N, Vulnerable.NS);
        assertEquals(620, entry(board, "4S", Direction.N, 0).getPoints());
        assertEquals(-420, entry(board, "4S", Direction.E, 0).getPoints());
        assertEquals(0, entry(board, "pass", null, 0).getPoints());
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 0})
    public void rejectsNonPositiveBoardNumber(int number) {
        assertThrows(DomainValidationException.class, () -> new Board(number));
    }

    @Test
    public void impossibleTrickCountsAreRejectedWithoutChangingExistingResult() {
        BoardEntry entry = entry(new Board(1), "4S", Direction.N, 0);
        assertThrows(DomainValidationException.class, () -> entry.setResult(new Contract("4S"), Direction.N, null, 4));
        assertThrows(DomainValidationException.class, () -> entry.setResult(new Contract("4S"), Direction.N, null, -11));
        assertEquals(420, entry.getPoints());
        assertEquals(0, entry.getResult());
    }

    private BoardEntry entry(Board board, String contract, Direction declarer, int result) {
        return new BoardEntry(UUID.randomUUID(), board, null, null, new Contract(contract), declarer, null, result, null);
    }
}
