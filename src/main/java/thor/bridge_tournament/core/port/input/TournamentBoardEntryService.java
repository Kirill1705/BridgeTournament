package thor.bridge_tournament.core.port.input;

import thor.bridge_tournament.core.port.dto.board.PairBoardResult;
import thor.bridge_tournament.core.port.dto.board.RawBoardEntry;
import thor.bridge_tournament.core.domain.board.PairSide;
import thor.bridge_tournament.core.port.dto.tournament.TournamentEntryConflictDto;

import java.util.List;
import java.util.UUID;

public interface TournamentBoardEntryService {
    /**
     * @param userId внутренний идентификатор игрока, отправившего результат; не идентификатор судьи или партнёра
     * @param opponentId id одного из игроков пары оппонентов
     */
    PairBoardResult addTournamentBoardEntryForPlayer(UUID userId, int boardNumber, RawBoardEntry entry, UUID opponentId);

    /**
     * Для свободной встречи указываются соперник и сторона пары автора.
     * Для встречи по расписанию оба значения должны быть null.
     */
    PairBoardResult addTournamentBoardEntryForPlayer(UUID userId, int boardNumber, RawBoardEntry entry, UUID opponentId, PairSide pairSide);

    PairBoardResult addTournamentBoardEntryOutsideMovement(UUID userId, int boardNumber, RawBoardEntry entry,
                                                          UUID opponentId, PairSide pairSide);

    /**
     * Судья может ввести или перезаписать результат встречи в своём текущем турнире.
     * Проверяется, что игроки представляют противоположные пары встречи на указанной сдаче.
     * При перезаписи сохраняется идентификатор записи, автором становится судья.
     * @param tdId внутренний идентификатор судьи, отправившего результат
     * @param boardNumber номер сдачи в турнире
     * @param entry контракт, разыгрывающий, атака и результат
     * @param firstPairPlayerId идентификатор любого игрока первой пары
     * @param secondPairPlayerId идентификатор любого игрока пары оппонентов; порядок NS/EW не важен
     * @return результат и пересчитанный протокол сдачи в этом турнире
     */
    PairBoardResult addTournamentBoardEntryByTd(UUID tdId, int boardNumber, RawBoardEntry entry, UUID firstPairPlayerId, UUID secondPairPlayerId);

    /**
     * Replaces conflicting free-tournament meetings only if they still match the snapshot confirmed by the director.
     * A changed snapshot produces a new TournamentEntryConflictException; no changes are committed.
     */
    PairBoardResult addTournamentBoardEntryByTd(UUID tdId, int boardNumber, RawBoardEntry entry,
                                               UUID firstPairPlayerId, UUID secondPairPlayerId,
                                               List<TournamentEntryConflictDto> confirmedConflicts);
}
