package thor.bridge_tournament.core.port.input;

import java.util.UUID;
import thor.bridge_tournament.core.domain.board.Direction;
import thor.bridge_tournament.core.port.dto.board.BoardHandContextDto;
import thor.bridge_tournament.core.port.dto.board.BoardHandResultDto;

public interface BoardDealService {
    int addPbn(UUID tdId, String pbn);

    BoardHandContextDto getHandContext(UUID userId);

    /** Возвращает существующую руку либо null; проверяет доступ до начала ввода карт. */
    String getHandForEntry(UUID userId, UUID tournamentId, int boardNumber, Direction direction);

    String getHandForEntry(UUID userId, int boardId, Direction direction);

    /** confirmedPreviousHand — рука, перезапись которой подтверждена, или null для новой руки. */
    void setHand(UUID userId, UUID tournamentId, int boardNumber, Direction direction, String hand, String confirmedPreviousHand);

    void setHand(UUID userId, int boardId, Direction direction, String hand, String confirmedPreviousHand);

    BoardHandResultDto restoreHand(UUID userId, UUID tournamentId, int boardNumber);

    BoardHandResultDto restoreHand(UUID userId, int boardId);
}
