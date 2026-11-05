package thor.bridge_tournament.infrastructure;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import thor.bridge_tournament.core.domain.board.Direction;
import thor.bridge_tournament.core.domain.board.Deal;
import thor.bridge_tournament.core.domain.card.Card;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.mapping.DealMapper;
import thor.bridge_tournament.core.mapping.DoubleDummyMapper;
import thor.bridge_tournament.core.port.dto.board.DoubleDummyDto;
import thor.bridge_tournament.core.port.dto.board.BoardDetailsDto;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

public class PbnReaderTests {
    private final PbnReaderImpl reader = new PbnReaderImpl();
    private static final String DEAL = "AQ95.Q852.KQ4.Q4 KT4.J3.T9653.A97 876.AKT97.AJ8.J5 J32.64.72.KT8632";

    @ParameterizedTest
    @ValueSource(strings = {"deals-1-16.pbn", "deals-23-30.pbn"})
    public void readsActualPbnExamplesIncludingVoidsTablesAndDifferentStartingSeats(String name) throws Exception {
        Map<Integer, BoardDetailsDto> boards = reader.read(Files.readString(Path.of("src/test/resources/pbn", name)));
        assertEquals(name.equals("deals-1-16.pbn") ? 16 : 8, boards.size());
        boards.values().forEach(dto -> {
            Deal deal = DealMapper.fromDto(dto.deal());
            assertEquals(52, deal.hands().values().stream().flatMap(hand -> hand.cards().stream()).distinct().count());
            assertEquals(dto.deal(), DealMapper.toDto(deal));
            assertEquals(dto.doubleDummy(), DoubleDummyMapper.toDto(DoubleDummyMapper.fromDto(dto.doubleDummy())));
        });
        if (name.equals("deals-23-30.pbn")) {
            assertEquals("QJ3.Q82.AQJ86.84", boards.get(23).deal().hands().get("S"));
            assertEquals("98.T5.KT754.7632", boards.get(23).deal().hands().get("N"));
            assertEquals("JT6.Q82.AQ76.K87", boards.get(24).deal().hands().get("W"));
            assertEquals("KJ9.AQJ4.KQ.AK97", boards.get(26).deal().hands().get("E"));
            assertEquals(new DoubleDummyDto.TricksDto(3, 7, 2, 2, 3), boards.get(23).doubleDummy().tricks().get("N"));
            assertEquals(new DoubleDummyDto.TricksDto(10, 6, 11, 11, 8), boards.get(23).doubleDummy().tricks().get("E"));
        } else {
            assertEquals("K52..9876.AKT864", boards.get(10).deal().hands().get("W"));
            assertEquals(new DoubleDummyDto.TricksDto(5, 6, 9, 9, 7), boards.get(1).doubleDummy().tricks().get("N"));
        }
    }

    @Test
    public void standardTableAndCompactExtensionIndependentlyDecodeTheSameActualFile() throws Exception {
        String pbn = Files.readString(Path.of("src/test/resources/pbn/deals-23-30.pbn"));
        Map<Integer, BoardDetailsDto> compactOnly = reader.read(pbn.replaceAll("(?s)\\[OptimumResultTable[^]]*].*?(?=\\[|\\z)", ""));
        Map<Integer, BoardDetailsDto> tableOnly = reader.read(pbn.replaceAll("\\[DoubleDummyTricks[^]]*]", ""));
        assertEquals(reader.read(pbn), compactOnly);
        assertEquals(compactOnly, tableOnly);
    }

    @Test
    public void tablesHonorColumnNamesFormattingQuotedExtrasArbitraryRowOrderAndAllDeclarers() {
        String encoded = "0123456789abcd012345";
        var rows = new java.util.ArrayList<String>();
        List<String> sides = List.of("N", "S", "E", "W");
        List<String> strains = List.of("NT", "S", "H", "D", "C");
        for (int side = 0; side < 4; side++) {
            for (int strain = 0; strain < 5; strain++) {
                rows.add(Character.digit(encoded.charAt(side * 5 + strain), 16) + " " + sides.get(side)
                        + " " + strains.get(strain) + " \"extra column\"");
            }
        }
        java.util.Collections.reverse(rows);
        BoardDetailsDto table = reader.read("[Board \"1\"][OptimumResultTable \"+Result\\2R;Declarer;Denomination\\2R;Note\"]\n"
                + String.join(" ", rows)).get(1);
        BoardDetailsDto compact = reader.read("[Board \"1\"][DoubleDummyTricks \"" + encoded + "\"]").get(1);
        assertEquals(compact, table);
        assertNull(table.deal());
        assertEquals(new DoubleDummyDto.TricksDto(0, 13, 12, 11, 10), table.doubleDummy().tricks().get("E"));
        assertEquals(new DoubleDummyDto.TricksDto(9, 8, 7, 6, 5), table.doubleDummy().tricks().get("S"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"N NT ?", "N NT 0", "N NT -"})
    public void incompleteOptionalTablesDoNotInventTrickCountsOrDiscardTheDeal(String row) {
        BoardDetailsDto board = reader.read("[Board \"1\"][Deal \"N:" + DEAL
                + "\"][OptimumResultTable \"Declarer;Denomination;Result\"]\n" + row).get(1);
        assertNotNull(board.deal());
        assertNull(board.doubleDummy());
    }

    @ParameterizedTest
    @ValueSource(strings = {"[Ability \"N:7996F\"]", "[Ability \"Q:79965\"]", "[DoubleDummyTricks \"0123\"]",
            "[DoubleDummyTricks \"0123456789abcd01234f\"]",
            "[OptimumResultTable \"Declarer;Denomination;Result\"] N NT 14",
            "[OptimumResultTable \"Declarer;Denomination;Result\"] N XX 3",
            "[OptimumResultTable \"Declarer;Denomination;Result\"] N NT",
            "[DoubleDummyTricks \"0123456789abcd012345\"][OptimumResultTable \"Declarer;Denomination;Result\"] N NT 1"})
    public void invalidOrContradictoryOptionalDataIsRejected(String analysis) {
        assertThrows(DomainValidationException.class, () -> reader.read("[Board \"1\"][Deal \"N:" + DEAL + "\"]" + analysis));
    }

    @Test
    public void allFourOrientationsAndCommentsProduceTheSameDeal() {
        Map<Integer, BoardDetailsDto> expected = reader.read("[Board \"1\"][Deal \"N:" + DEAL + "\"]");
        List<String> hands = List.of(DEAL.split(" "));
        for (Direction side : Direction.values()) {
            var rotated = new java.util.ArrayList<>(hands);
            java.util.Collections.rotate(rotated, -side.ordinal());
            String pbn = "{ [Board \"999\"] }\n% [Deal \"bad\"]\n[Board \"1\"]\n[Deal \"" + side + ":" + String.join(" ", rotated) + "\"]";
            assertEquals(expected, reader.read(pbn));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "[Board \"0\"]", "[Board \"x\"]", "[Board \"1\"][Deal \"N:- - - -\"]",
            "[Board \"1\"][Deal \"N:AA... - - -\"]", "[Deal \"N:bad\"]", "{ unfinished", "[Board \"1]"})
    public void rejectsInvalidAndIncompleteFiles(String content) {
        assertThrows(DomainValidationException.class, () -> reader.read(content));
    }

    @Test
    public void rejectsDuplicateCardsAcrossHandsAndConflictingDealsButAcceptsRepeatedIdenticalGames() {
        String first = "[Board \"1\"][Deal \"N:" + DEAL + "\"]";
        assertThrows(DomainValidationException.class, () -> reader.read(first.replace("KT4.J3.T9653.A97", "AQ95.Q852.KQ4.Q4")));
        assertThrows(DomainValidationException.class, () -> reader.read(first + first.replace("N:", "E:")));
        assertEquals(1, reader.read(first + first).size());
    }

    @Test
    public void openingLeaderIsClockwiseFromDeclarerAndReadingOldEntriesDoesNotValidateTheirLead() {
        Deal deal = DealMapper.fromDto(reader.read("[Board \"1\"][Deal \"N:" + DEAL + "\"]").get(1).deal());
        for (Direction declarer : Direction.values()) {
            Direction leader = Direction.values()[(declarer.ordinal() + 1) % 4];
            Card lead = deal.hands().get(leader).cards().iterator().next();
            var board = new thor.bridge_tournament.core.domain.board.Board(1, 1, Direction.N,
                    thor.bridge_tournament.core.domain.board.Vulnerable.NO_ONE, deal);
            var entry = new thor.bridge_tournament.core.domain.board.BoardEntry(null, board, null, null,
                    new thor.bridge_tournament.core.domain.Contract("4S"), declarer, lead, 0, null);
            assertNull(entry.leadWarning());
            assertDoesNotThrow(entry::validateLead);
            Card wrongLead = deal.hands().get(declarer).cards().iterator().next();
            var old = new thor.bridge_tournament.core.domain.board.BoardEntry(null, board, null, null,
                    new thor.bridge_tournament.core.domain.Contract("4S"), declarer, wrongLead, 0, null);
            assertTrue(old.leadWarning().contains(leader.name()));
            assertThrows(DomainValidationException.class, old::validateLead);
        }
    }
}
