package thor.bridge_tournament.infrastructure.dds;

import org.dds.ffm.Dds;
import org.dds.ffm.DdsStatus;
import thor.bridge_tournament.core.domain.board.Direction;
import thor.bridge_tournament.core.mapping.DealMapper;
import thor.bridge_tournament.core.port.dto.board.DealDto;
import thor.bridge_tournament.core.port.dto.board.DoubleDummyDto;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.stream.Collectors;

import static java.lang.foreign.ValueLayout.JAVA_INT;

public class DdsJavaSolver implements DoubleDummySolver {
    private final String libraryPath;
    private Dds library;

    public DdsJavaSolver(String libraryPath) {
        this.libraryPath = libraryPath;
    }

    @Override
    public DoubleDummyDto calculate(DealDto deal) {
        DealDto normalized = DealMapper.toDto(DealMapper.fromDto(deal));
        if (normalized == null || normalized.hands().size() != Direction.values().length) {
            throw new IllegalArgumentException("Для DDS нужен полный расклад из 52 карт");
        }
        String pbn = "N:" + Arrays.stream(Direction.values()).map(side -> normalized.hands().get(side.name()))
                .collect(Collectors.joining(" "));
        Dds dds = library();
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment input = arena.allocate(Dds.DD_TABLE_DEAL_PBN);
            input.fill((byte) 0);
            input.setString(0, pbn);
            MemorySegment result = arena.allocate(Dds.DD_TABLE_RESULTS);
            result.fill((byte) 0);
            MemorySegment context = dds.createSolverContext();
            if (context.address() == 0) throw new IllegalStateException("DDS не смог создать контекст расчёта");
            try {
                int status = dds.calcDdTablePbn(context, input, result);
                if (status != DdsStatus.RETURN_NO_FAULT) {
                    throw new IllegalStateException("DDS вернул ошибку " + DdsStatus.name(status));
                }
                var tricks = new HashMap<String, DoubleDummyDto.TricksDto>();
                for (Direction side : Direction.values()) {
                    // DDS stores S, H, D, C, NT by declarer N, E, S, W.
                    tricks.put(side.name(), new DoubleDummyDto.TricksDto(value(result, 3, side), value(result, 2, side),
                            value(result, 1, side), value(result, 0, side), value(result, 4, side)));
                }
                return new DoubleDummyDto(tricks);
            } finally {
                dds.destroySolverContext(context);
            }
        }
    }

    private synchronized Dds library() {
        if (library == null) library = libraryPath.isBlank() ? Dds.loadEmbedded() : Dds.load(Path.of(libraryPath));
        return library;
    }

    private int value(MemorySegment table, int strain, Direction side) {
        return table.getAtIndex(JAVA_INT, (long) strain * Direction.values().length + side.ordinal());
    }
}
