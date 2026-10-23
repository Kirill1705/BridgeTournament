package thor.bridge_tournament.core.port.output;

import thor.bridge_tournament.core.port.dto.board.PairBoardResult;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;

import java.util.UUID;

/** Delivers an already calculated result to a player through their external account. */
public interface BoardResultSender {
    /** Sends only the HTML protocol with its score caption. */
    void sendProtocol(UUID userId, PairBoardResult result);

    /** Sends the entry details and raw score with confirm/reject actions, without a protocol. */
    void requestConfirmation(UUID userId, PairBoardResult result);

    /** Sends the entry details followed by the HTML protocol with its score caption. */
    void sendFullResult(UUID userId, PairBoardResult result);

    void sendRejection(UUID userId, BoardEntryDto entry);
}
