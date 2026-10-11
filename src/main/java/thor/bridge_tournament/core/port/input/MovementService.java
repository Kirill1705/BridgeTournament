package thor.bridge_tournament.core.port.input;

import thor.bridge_tournament.core.port.dto.board.PairBoardResult;
import thor.bridge_tournament.core.port.dto.board.RawBoardEntry;
import thor.bridge_tournament.core.port.dto.movement.MovementDto;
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

    void addMovement(MovementDto movementDto);
}
