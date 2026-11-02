package thor.bridge_tournament.core.mapping;

import thor.bridge_tournament.core.domain.board.Direction;
import thor.bridge_tournament.core.domain.board.DoubleDummyTable;
import thor.bridge_tournament.core.port.dto.board.DoubleDummyDto;

import java.util.EnumMap;
import java.util.HashMap;

public final class DoubleDummyMapper {
    private DoubleDummyMapper() {}

    public static DoubleDummyTable fromDto(DoubleDummyDto dto) {
        if (dto == null) return null;
        var tricks = new EnumMap<Direction, DoubleDummyTable.Tricks>(Direction.class);
        dto.tricks().forEach((side, value) -> tricks.put(Direction.valueOf(side), new DoubleDummyTable.Tricks(
                value.clubs(), value.diamonds(), value.hearts(), value.spades(), value.noTrump())));
        return new DoubleDummyTable(tricks);
    }

    public static DoubleDummyDto toDto(DoubleDummyTable table) {
        if (table == null) return null;
        var tricks = new HashMap<String, DoubleDummyDto.TricksDto>();
        table.tricks().forEach((side, value) -> tricks.put(side.name(), new DoubleDummyDto.TricksDto(
                value.clubs(), value.diamonds(), value.hearts(), value.spades(), value.noTrump())));
        return new DoubleDummyDto(tricks);
    }
}
