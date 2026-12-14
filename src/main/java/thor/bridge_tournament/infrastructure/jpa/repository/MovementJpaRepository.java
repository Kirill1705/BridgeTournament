package thor.bridge_tournament.infrastructure.jpa.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;
import thor.bridge_tournament.core.port.dto.movement.MovementTemplateSummaryDto;
import thor.bridge_tournament.infrastructure.jpa.MovementEntity;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Repository
public interface MovementJpaRepository extends JpaRepository<MovementEntity, UUID> {
    @Query(value = """
        SELECT m.* FROM movements m
        JOIN UNNEST(:rounds) WITH ORDINALITY AS r(value, idx)
        ON m.rounds_count = r.value
        WHERE m.type = :type AND m.pairs_count = :pairsCount AND m.author_id IS NULL AND m.author_label IS NULL AND m.description IS NULL
        ORDER BY r.idx
        LIMIT 1
        """, nativeQuery = true)
    Optional<MovementEntity> findMovement(String type, int pairsCount, Integer[] rounds);

    Optional<MovementEntity> findFirstByPairsCountAndRoundsCountAndTypeAndAuthorIdIsNullAndAuthorLabelIsNullAndDescriptionIsNull(
            int pairsCount, int roundsCount, String type);

    @Query(value = """
        SELECT m.* FROM movements m
        WHERE (m.author_id IS NULL OR m.author_id IN (:authors))
            AND ((m.type = 'howell' AND m.pairs_count = :pairSlots AND mod(:boardCount, m.rounds_count) = 0)
                OR (m.type = 'team_round_robin'
                    AND (m.pairs_count = :teamPairCount
                        OR (mod(:teamPairCount, 4) = 2 AND m.pairs_count = :teamPairCount + 2))))
        ORDER BY m.rounds_count, m.type, m.author_id NULLS FIRST, m.id
        """, nativeQuery = true)
    List<MovementEntity> findTemplates(Set<UUID> authors, int boardCount, int pairSlots, int teamPairCount);

    @Query("""
            SELECT new thor.bridge_tournament.core.port.dto.movement.MovementTemplateSummaryDto(
                m.id, m.type, m.pairsCount, m.roundsCount, m.description)
            FROM MovementEntity m WHERE m.authorId = :authorId
            ORDER BY m.type, m.pairsCount, m.roundsCount, m.description, m.id
            """)
    List<MovementTemplateSummaryDto> findPersonalTemplates(UUID authorId);

    @Query("SELECT m FROM MovementEntity m WHERE m.id = :templateId AND m.authorId = :authorId")
    Optional<MovementEntity> findPersonalTemplate(UUID authorId, UUID templateId);
}
