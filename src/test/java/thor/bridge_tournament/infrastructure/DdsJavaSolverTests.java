package thor.bridge_tournament.infrastructure;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import thor.bridge_tournament.core.port.dto.board.BoardDetailsDto;
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.board.OpeningLeadsDto;
import thor.bridge_tournament.core.port.dto.board.DealDto;
import thor.bridge_tournament.core.port.dto.board.DoubleDummyDto;
import thor.bridge_tournament.infrastructure.dds.DdsJavaSolver;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

public class DdsJavaSolverTests {
    @Test
    public void scoresEveryOpeningLeadForDeclarerIncludingEquivalentRanksAndTens() throws Exception {
        DealDto deal = new PbnReaderImpl().read(Files.readString(Path.of("src/test/resources/pbn/deals-1-16.pbn")))
                .get(1).deal();
        var board = new BoardDto(1, 1, "N", "-", deal);
        var solver = new DdsJavaSolver("");
        var nt = new BoardEntryDto(UUID.randomUUID(), board, null, null, null, "3NTx", "N", "sK", 0, 0);
        OpeningLeadsDto leads = solver.openingLeads(nt);
        assertEquals("E", leads.leader());
        assertEquals(13, leads.results().size());
        for (String card : new String[]{"sK", "sT", "s4"}) assertEquals(1, leads.results().get(card));
        for (String card : new String[]{"cA", "c9", "c7"}) assertEquals(-2, leads.results().get(card));
        for (String card : new String[]{"hJ", "h3", "dT", "d9", "d6", "d5", "d3"}) assertEquals(0, leads.results().get(card));
        var hearts = new BoardEntryDto(UUID.randomUUID(), board, null, null, null, "4H", "S", "cK", 0, 0);
        OpeningLeadsDto other = solver.openingLeads(hearts);
        assertEquals("W", other.leader());
        assertEquals(-1, other.results().get("cT"));
        assertEquals(0, other.results().get("cK"));
        assertFalse(OpeningLeadsDto.applicable(new BoardEntryDto(UUID.randomUUID(), board, null, null, null,
                "pass", null, null, 0, 0)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"deals-1-16.pbn", "deals-23-30.pbn"})
    public void actualNativeSolverReproducesAllTwentyImportedTrickCounts(String file) throws Exception {
        BoardDetailsDto expected = new PbnReaderImpl().read(Files.readString(Path.of("src/test/resources/pbn", file)))
                .entrySet().stream().min(Map.Entry.comparingByKey()).orElseThrow().getValue();
        DoubleDummyDto actual = new DdsJavaSolver("").calculate(expected.deal());
        assertEquals(expected.doubleDummy(), actual);
    }

    @Test
    public void missingNativeLibraryAndIncompleteDealFailInsteadOfInventingTrickCounts() {
        var incomplete = new DealDto(Map.of("N", "AKQJT98765432..."));
        assertThrows(IllegalArgumentException.class, () -> new DdsJavaSolver("").calculate(incomplete));
        var full = new DealDto(Map.of("N", "AKQJT98765432...", "E", ".AKQJT98765432..",
                "S", "..AKQJT98765432.", "W", "...AKQJT98765432"));
        assertThrows(RuntimeException.class, () -> new DdsJavaSolver("/missing/dds/libdds.so").calculate(full));
    }
}
