package thor.bridge_tournament.infrastructure;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import thor.bridge_tournament.core.port.dto.board.BoardDetailsDto;
import thor.bridge_tournament.core.port.dto.board.DealDto;
import thor.bridge_tournament.core.port.dto.board.DoubleDummyDto;
import thor.bridge_tournament.infrastructure.dds.DdsJavaSolver;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

public class DdsJavaSolverTests {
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
