package thor.bridge_tournament.core.port.output.repository;

import thor.bridge_tournament.core.domain.tournament.MovementType;
import thor.bridge_tournament.core.port.dto.movement.MovementDto;
import thor.bridge_tournament.core.port.dto.movement.MovementTemplateDto;
import thor.bridge_tournament.core.port.dto.movement.MovementTemplateSummaryDto;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public interface MovementRepository {
    Optional<MovementDto> find(MovementType type, int pairsCount, List<Integer> roundsQuantities);

    void saveTemplate(MovementTemplateDto template);

    List<MovementTemplateDto> findTemplates(Set<UUID> authors, int boardCount, int pairSlots, int teamPairCount);

    List<MovementTemplateSummaryDto> findPersonalTemplates(UUID authorId);

    Optional<MovementTemplateDto> findPersonalTemplate(UUID authorId, UUID templateId);

    void save(MovementDto movementDto);

    Optional<UUID> find(int pairsCount, int roundsCount, String movementType);
    void lockTemplate(int pairsCount, int roundsCount, String movementType);

    void delete(UUID uuid);
}
