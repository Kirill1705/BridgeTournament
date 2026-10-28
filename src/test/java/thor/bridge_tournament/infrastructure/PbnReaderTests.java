package thor.bridge_tournament.infrastructure;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import thor.bridge_tournament.core.domain.board.Direction;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.mapping.DealMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PbnReaderTests {
    private final PbnReaderImpl reader = new PbnReaderImpl();
    private static final String DEAL = "AQ95.Q852.KQ4.Q4 KT4.J3.T9653.A97 876.AKT97.AJ8.J5 J32.64.72.KT8632";

    @ParameterizedTest
    @ValueSource(strings = {"deals-1-16.pbn", "deals-23-30.pbn"})
    void readsActualPbnExamplesIncludingVoidsTablesAndDifferentStartingSeats(String name) throws Exception {
        var boards = reader.read(Files.readString(Path.of("src/test/resources/pbn", name)));
        assertEquals(name.equals("deals-1-16.pbn") ? 16 : 8, boards.size());
        boards.values().forEach(dto -> {
            var deal = DealMapper.fromDto(dto);
            assertEquals(52, deal.hands().values().stream().flatMap(hand -> hand.cards().stream()).distinct().count());
            assertEquals(dto, DealMapper.toDto(deal));
        });
        if (name.equals("deals-23-30.pbn")) {
            assertEquals("QJ3.Q82.AQJ86.84", boards.get(23).hands().get("S"));
            assertEquals("98.T5.KT754.7632", boards.get(23).hands().get("N"));
            assertEquals("JT6.Q82.AQ76.K87", boards.get(24).hands().get("W"));
            assertEquals("KJ9.AQJ4.KQ.AK97", boards.get(26).hands().get("E"));
        } else assertEquals("K52..9876.AKT864", boards.get(10).hands().get("W"));
    }

    @Test
    void allFourOrientationsAndCommentsProduceTheSameDeal() {
        var expected = reader.read("[Board \"1\"][Deal \"N:" + DEAL + "\"]");
        var hands = List.of(DEAL.split(" "));
        for (var side : Direction.values()) {
            var rotated = new java.util.ArrayList<>(hands);
            java.util.Collections.rotate(rotated, -side.ordinal());
            String pbn = "{ [Board \"999\"] }\n% [Deal \"bad\"]\n[Board \"1\"]\n[Deal \"" + side + ":" + String.join(" ", rotated) + "\"]";
            assertEquals(expected, reader.read(pbn));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "[Board \"0\"]", "[Board \"x\"]", "[Board \"1\"][Deal \"N:- - - -\"]",
            "[Board \"1\"][Deal \"N:AA... - - -\"]", "[Deal \"N:bad\"]", "{ unfinished", "[Board \"1]"})
    void rejectsInvalidAndIncompleteFiles(String content) {
        assertThrows(DomainValidationException.class, () -> reader.read(content));
    }

    @Test
    void rejectsDuplicateCardsAcrossHandsAndConflictingDealsButAcceptsRepeatedIdenticalGames() {
        String first = "[Board \"1\"][Deal \"N:" + DEAL + "\"]";
        assertThrows(DomainValidationException.class, () -> reader.read(first.replace("KT4.J3.T9653.A97", "AQ95.Q852.KQ4.Q4")));
        assertThrows(DomainValidationException.class, () -> reader.read(first + first.replace("N:", "E:")));
        assertEquals(1, reader.read(first + first).size());
    }

    @Test
    void openingLeaderIsClockwiseFromDeclarerAndReadingOldEntriesDoesNotValidateTheirLead() {
        var deal = DealMapper.fromDto(reader.read("[Board \"1\"][Deal \"N:" + DEAL + "\"]").get(1));
        for (var declarer : Direction.values()) {
            var leader = Direction.values()[(declarer.ordinal() + 1) % 4];
            var lead = deal.hands().get(leader).cards().iterator().next();
            var board = new thor.bridge_tournament.core.domain.board.Board(1, 1, Direction.N,
                    thor.bridge_tournament.core.domain.board.Vulnerable.NO_ONE, deal);
            var entry = new thor.bridge_tournament.core.domain.board.BoardEntry(null, board, null, null,
                    new thor.bridge_tournament.core.domain.Contract("4S"), declarer, lead, 0, null);
            assertNull(entry.leadWarning());
            assertDoesNotThrow(entry::validateLead);
            var wrongLead = deal.hands().get(declarer).cards().iterator().next();
            var old = new thor.bridge_tournament.core.domain.board.BoardEntry(null, board, null, null,
                    new thor.bridge_tournament.core.domain.Contract("4S"), declarer, wrongLead, 0, null);
            assertTrue(old.leadWarning().contains(leader.name()));
            assertThrows(DomainValidationException.class, old::validateLead);
        }
    }
}
