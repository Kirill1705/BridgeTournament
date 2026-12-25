package thor.bridge_tournament.infrastructure.dds;

import org.dds.ffm.Dds;
import org.dds.ffm.DdsStatus;
import thor.bridge_tournament.core.domain.Contract;
import thor.bridge_tournament.core.domain.board.Direction;
import thor.bridge_tournament.core.mapping.DealMapper;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.board.DealDto;
import thor.bridge_tournament.core.port.dto.board.DoubleDummyDto;
import thor.bridge_tournament.core.port.dto.board.OpeningLeadsDto;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.stream.Collectors;

import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.MemoryLayout.PathElement.groupElement;

public class DdsJavaSolver implements DoubleDummySolver {
    private static final String SUITS = "shdc";
    private static final String RANKS = "23456789TJQKA";
    private final String libraryPath;
    private Dds library;

    public DdsJavaSolver(String libraryPath) {
        this.libraryPath = libraryPath;
    }

    private MemorySegment input(Arena arena, DealDto deal) {
        DealDto normalized = DealMapper.toDto(DealMapper.fromDto(deal));
        if (normalized == null || normalized.hands().size() != Direction.values().length) {
            throw new IllegalArgumentException("Для DDS нужен полный расклад из 52 карт");
        }
        String pbn = "N:" + Arrays.stream(Direction.values()).map(side -> normalized.hands().get(side.name()))
                .collect(Collectors.joining(" "));
        MemorySegment input = arena.allocate(Dds.DD_TABLE_DEAL_PBN);
        input.setString(0, pbn);
        return input;
    }

    private MemorySegment context(Dds dds) {
        MemorySegment context = dds.createSolverContext();
        if (context.address() == 0) throw new IllegalStateException("DDS не смог создать контекст расчёта");
        return context;
    }

    private void check(int status) {
        if (status != DdsStatus.RETURN_NO_FAULT) {
            throw new IllegalStateException("DDS вернул ошибку " + DdsStatus.name(status));
        }
    }

    @Override
    public DoubleDummyDto calculate(DealDto deal) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment input = input(arena, deal);
            Dds dds = library();
            MemorySegment result = arena.allocate(Dds.DD_TABLE_RESULTS);
            MemorySegment context = context(dds);
            try {
                check(dds.calcDdTablePbn(context, input, result));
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

    @Override
    public OpeningLeadsDto openingLeads(BoardEntryDto entry) {
        if (!OpeningLeadsDto.applicable(entry)) throw new IllegalArgumentException("Нужны контракт и полный расклад");
        var contract = new Contract(entry.contract());
        Direction leader = Direction.valueOf(entry.declarer()).next();
        int strain = switch (contract.denomination()) {
            case S -> 0;
            case H -> 1;
            case D -> 2;
            case C -> 3;
            case NT -> 4;
        };
        Dds dds = library();
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment deal = arena.allocate(Dds.DEAL);
            deal.set(JAVA_INT, Dds.DEAL.byteOffset(groupElement("trump")), strain);
            deal.set(JAVA_INT, Dds.DEAL.byteOffset(groupElement("first")), leader.ordinal());
            check(dds.convertFromPbn(input(arena, entry.board().deal()),
                    deal.asSlice(Dds.DEAL.byteOffset(groupElement("remainCards")))));
            MemorySegment future = arena.allocate(Dds.FUTURE_TRICKS);
            MemorySegment context = context(dds);
            try {
                // solutions=3 scores every possible lead. mode=1 also scores a single equivalent group.
                check(dds.solveBoard(context, deal, -1, 3, 1, future));
                var results = new HashMap<String, Integer>();
                int count = future.get(JAVA_INT, Dds.FUTURE_TRICKS.byteOffset(groupElement("cards")));
                for (int i = 0; i < count; i++) {
                    char suit = SUITS.charAt(cardValue(future, "suit", i));
                    int ranks = cardValue(future, "equals", i) | (1 << cardValue(future, "rank", i));
                    // The side on lead is defending, so DDS returns defensive tricks.
                    int tricks = 13 - cardValue(future, "score", i);
                    if (tricks < 0 || tricks > 13) throw new IllegalStateException("DDS не оценил атаку");
                    for (int rank = 2; rank <= 14; rank++) {
                        if ((ranks & (1 << rank)) != 0) {
                            results.put("" + suit + RANKS.charAt(rank - 2), tricks - (6 + contract.level()));
                        }
                    }
                }
                return new OpeningLeadsDto(entry.contract(), entry.declarer(), leader.name(), results);
            } finally {
                dds.destroySolverContext(context);
            }
        }
    }

    private int cardValue(MemorySegment future, String field, int index) {
        return future.get(JAVA_INT, Dds.FUTURE_TRICKS.byteOffset(groupElement(field)) + index * JAVA_INT.byteSize());
    }

    private synchronized Dds library() {
        if (library == null) library = libraryPath.isBlank() ? Dds.loadEmbedded() : Dds.load(Path.of(libraryPath));
        return library;
    }

    private int value(MemorySegment table, int strain, Direction side) {
        return table.getAtIndex(JAVA_INT, (long) strain * Direction.values().length + side.ordinal());
    }
}
