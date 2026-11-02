package thor.bridge_tournament.infrastructure.mapping;

import org.mapstruct.BeanMapping;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.ReportingPolicy;
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.infrastructure.jpa.BoardEntity;
import thor.bridge_tournament.core.port.dto.board.DealDto;
import thor.bridge_tournament.core.port.dto.board.DoubleDummyDto;
import thor.bridge_tournament.infrastructure.jpa.DoubleDummyTricksEntity;
import java.util.Map;
import java.util.HashMap;

@Mapper(componentModel = "spring")
public interface BoardMapper {
    @BeanMapping(unmappedTargetPolicy = ReportingPolicy.ERROR)
    @Mapping(target = "deal", source = "hands")
    BoardDto toDto(BoardEntity board);

    @Mapping(target = "hands", source = "deal")
    BoardEntity toJpa(BoardDto dto);

    default DealDto toDeal(Map<String, String> hands) {
        return hands == null || hands.isEmpty() ? null : new DealDto(hands);
    }

    default Map<String, String> toHands(DealDto deal) {
        return deal == null ? new HashMap<>() : new HashMap<>(deal.hands());
    }

    DoubleDummyDto.TricksDto toDto(DoubleDummyTricksEntity entity);

    DoubleDummyTricksEntity toJpa(DoubleDummyDto.TricksDto dto);

    default DoubleDummyDto toDoubleDummy(Map<String, DoubleDummyTricksEntity> values) {
        if (values == null || values.isEmpty()) return null;
        var tricks = new HashMap<String, DoubleDummyDto.TricksDto>();
        values.forEach((side, value) -> tricks.put(side, toDto(value)));
        return new DoubleDummyDto(tricks);
    }

    default Map<String, DoubleDummyTricksEntity> toTricks(DoubleDummyDto dto) {
        var tricks = new HashMap<String, DoubleDummyTricksEntity>();
        if (dto != null) dto.tricks().forEach((side, value) -> tricks.put(side, toJpa(value)));
        return tricks;
    }
}
