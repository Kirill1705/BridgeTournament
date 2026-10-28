package thor.bridge_tournament.infrastructure.mapping;

import org.mapstruct.BeanMapping;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.ReportingPolicy;
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.infrastructure.jpa.BoardEntity;
import thor.bridge_tournament.core.port.dto.board.DealDto;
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
}
