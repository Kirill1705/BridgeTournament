package thor.bridge_tournament.infrastructure.mapping;

import org.mapstruct.BeanMapping;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;
import org.mapstruct.ReportingPolicy;
import thor.bridge_tournament.core.port.dto.tournament.TournamentDto;
import thor.bridge_tournament.infrastructure.jpa.TournamentEntity;

@Mapper(componentModel = "spring")
public interface TournamentMapper {
    @BeanMapping(unmappedTargetPolicy = ReportingPolicy.ERROR)
    TournamentDto toDto(TournamentEntity entity);

    @Mapping(target = "hasSchedule", ignore = true)
    @Mapping(target = "teamMovement", ignore = true)
    TournamentEntity toJpa(TournamentDto dto);

    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdTime", ignore = true)
    @Mapping(target = "updatedTime", ignore = true)
    @Mapping(target = "removed", ignore = true)
    @Mapping(target = "hasSchedule", ignore = true)
    @Mapping(target = "teamMovement", ignore = true)
    void update(TournamentDto dto, @MappingTarget TournamentEntity tournament);
}
