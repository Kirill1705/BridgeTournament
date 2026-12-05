package thor.bridge_tournament.core.port.input;

import thor.bridge_tournament.core.domain.board.Direction;
import thor.bridge_tournament.core.port.dto.board.BoardHandConflictDto;
import thor.bridge_tournament.core.port.dto.board.BoardHandContextDto;
import thor.bridge_tournament.core.port.dto.board.BoardHandResultDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentChoiceDto;

import java.util.List;
import java.util.UUID;

public interface BoardDealService {
    int addPbn(UUID tdId, String pbn);

    BoardHandContextDto getHandContext(UUID userId);

    List<TournamentChoiceDto> getTournamentChoices(UUID userId);

    /** Возвращает существующую руку либо null; проверяет доступ до начала ввода карт. */
    String getHandForEntry(UUID userId, UUID tournamentId, int boardNumber, Direction direction);

    String getHandForEntry(UUID userId, int boardId, Direction direction);

    /** Возвращает true при автовосстановлении четвёртой руки. confirmedPreviousHand — подтверждённая рука или null. */
    boolean setHand(UUID userId, UUID tournamentId, int boardNumber, Direction direction, String hand, String confirmedPreviousHand);

    boolean setHand(UUID userId, int boardId, Direction direction, String hand, String confirmedPreviousHand);

    void resolveHandConflict(UUID userId, UUID tournamentId, int boardNumber, Direction direction, String hand,
                             String confirmedPreviousHand, BoardHandConflictDto.Confirmation confirmation);

    void resolveHandConflict(UUID userId, int boardId, Direction direction, String hand, String confirmedPreviousHand,
                             BoardHandConflictDto.Confirmation confirmation);

    void clearDealByNumber(UUID userId, int boardNumber);

    void clearDealByNumber(UUID userId, UUID tournamentId, int boardNumber);

    void clearDealById(UUID userId, int boardId);

    BoardHandResultDto restoreHand(UUID userId, UUID tournamentId, int boardNumber);

    BoardHandResultDto restoreHand(UUID userId, int boardId);
}
