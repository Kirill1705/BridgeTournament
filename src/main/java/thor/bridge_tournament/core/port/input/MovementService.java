package thor.bridge_tournament.core.port.input;

import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.dto.movement.MovementDto;
import thor.bridge_tournament.core.port.dto.movement.MovementTemplateDto;
import thor.bridge_tournament.core.port.dto.movement.MovementTemplateSummaryDto;
import thor.bridge_tournament.core.port.dto.movement.PairMovementEntryDto;
import thor.bridge_tournament.core.port.dto.movement.PairMovementNextRoundInfo;

import java.util.List;
import java.util.UUID;

public interface MovementService {
    List<PairMovementEntryDto> getMovementCard(UUID userId);

    PairMovementNextRoundInfo getMovementNextRound(UUID userId);

    /**
     * Возвращает карточку пары игрока в текущем турнире судьи, независимо от текущего турнира игрока.
     * @param tdId внутренний идентификатор судьи, отправившего команду
     * @param playerId внутренний идентификатор игрока, чью карточку нужно получить
     */
    List<PairMovementEntryDto> getMovementCardByTd(UUID tdId, UUID playerId);

    List<PairDto> getPairsForWithdrawal(UUID tdId);

    /**
     * Снимает сдачу с основной очереди обеих пар встречи.
     * Если результат существует, требуется подтверждение с актуальным снимком записи;
     * после подтверждения результат и сдача в расписании этой встречи удаляются.
     * @return true, если удалён существовавший результат; false, если сдача отложена для доигрывания
     */
    boolean withdrawBoard(UUID tdId, UUID playerId, int boardNumber, BoardEntryDto confirmedEntry);

    default boolean withdrawBoard(UUID tdId, UUID playerId, int boardNumber) {
        return withdrawBoard(tdId, playerId, boardNumber, null);
    }

    void addMovement(MovementDto movementDto);

    default void addMovementTemplate(UUID authorId, String description, MovementDto movementDto) {
        addMovementTemplate(authorId, null, description, movementDto);
    }

    void addMovementTemplate(UUID authorId, String authorLabel, String description, MovementDto movementDto);

    List<MovementTemplateSummaryDto> getPersonalTemplates(UUID authorId);

    MovementTemplateDto getPersonalTemplate(UUID authorId, UUID templateId);
}
