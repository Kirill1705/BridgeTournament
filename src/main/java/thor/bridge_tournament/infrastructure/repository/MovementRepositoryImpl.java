package thor.bridge_tournament.infrastructure.repository;

import lombok.AllArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import thor.bridge_tournament.core.domain.tournament.MovementType;
import thor.bridge_tournament.core.port.dto.movement.MovementDto;
import thor.bridge_tournament.core.port.dto.movement.MovementTemplateDto;
import thor.bridge_tournament.core.port.dto.movement.MovementTemplateSummaryDto;
import thor.bridge_tournament.core.port.output.repository.MovementRepository;
import thor.bridge_tournament.infrastructure.jpa.MovementEntity;
import thor.bridge_tournament.infrastructure.jpa.repository.MovementJpaRepository;
import thor.bridge_tournament.infrastructure.mapping.MovementMapper;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Repository
@AllArgsConstructor
public class MovementRepositoryImpl implements MovementRepository {
    private final MovementJpaRepository repository;
    private final JdbcTemplate jdbc;

    @Override
    public Optional<MovementDto> find(MovementType type, int pairsCount, List<Integer> roundsQuantities) {
        return repository.findMovement(type.name().toLowerCase(Locale.ROOT), pairsCount, roundsQuantities.toArray(new Integer[0]))
                .map(MovementMapper::toDto);
    }

    @Override
    public void saveTemplate(MovementTemplateDto template) {
        MovementEntity entity = MovementMapper.toEntity(template.movement());
        entity.setAuthorId(template.authorId());
        entity.setAuthorLabel(template.authorLabel());
        entity.setDescription(template.description());
        repository.save(entity);
    }

    @Override
    public List<MovementTemplateDto> findTemplates(Set<UUID> authors, int boardCount, int pairSlots, int teamPairCount) {
        return repository.findTemplates(authors, boardCount, pairSlots, teamPairCount).stream().map(this::template).toList();
    }

    @Override
    public List<MovementTemplateSummaryDto> findPersonalTemplates(UUID authorId) {
        return repository.findPersonalTemplates(authorId);
    }

    @Override
    public Optional<MovementTemplateDto> findPersonalTemplate(UUID authorId, UUID templateId) {
        return repository.findPersonalTemplate(authorId, templateId).map(this::template);
    }

    private MovementTemplateDto template(MovementEntity entity) {
        return new MovementTemplateDto(entity.getId(), entity.getAuthorId(), entity.getAuthorLabel(), entity.getDescription(),
                MovementMapper.toDto(entity));
    }

    @Override
    public void save(MovementDto movementDto) {
        repository.save(MovementMapper.toEntity(movementDto));
    }

    @Override
    public Optional<UUID> find(int pairsCount, int roundsCount, String movementType) {
        return repository.findFirstByPairsCountAndRoundsCountAndTypeAndAuthorIdIsNullAndAuthorLabelIsNullAndDescriptionIsNull(
                pairsCount, roundsCount, movementType).map(MovementEntity::getId);
    }

    @Override
    public void lockTemplate(int pairsCount, int roundsCount, String movementType) {
        jdbc.queryForObject("SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(?, 0))", Integer.class,
                "movement:" + movementType.toLowerCase(Locale.ROOT) + ":" + pairsCount + ":" + roundsCount);
    }

    @Override
    public void delete(UUID movementId) {
        repository.deleteById(movementId);
    }
}
