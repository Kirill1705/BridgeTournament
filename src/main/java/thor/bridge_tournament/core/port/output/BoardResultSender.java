package thor.bridge_tournament.core.port.output;

import thor.bridge_tournament.core.port.dto.board.PairBoardResult;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;

import java.util.UUID;
import java.util.Collection;

/** Delivers notifications and calculated results through a player's external account. */
public interface BoardResultSender {
    void sendMessage(UUID userId, String text);

    /** Batch delivery resolves external accounts in one query; failed recipients do not stop the others. */
    void sendMessage(Collection<UUID> userIds, String text);

    /** Sends only the HTML protocol with its NS score caption. */
    default void sendProtocol(UUID userId, PairBoardResult result) {
        sendProtocol(userId, result, false);
    }

    /** Uses the recipient's axis for the caption when requested and the recipient belongs to a pair. */
    void sendProtocol(UUID userId, PairBoardResult result, boolean ownPairPoints);

    /** Sends the entry details and raw score with confirm/reject actions, without a protocol. */
    void requestConfirmation(UUID userId, PairBoardResult result);

    /** Sends the entry details followed by the HTML protocol with its score caption. */
    default void sendFullResult(UUID userId, PairBoardResult result) {
        sendFullResult(userId, result, false);
    }

    void sendFullResult(UUID userId, PairBoardResult result, boolean ownPairPoints);

    void sendRejection(UUID userId, BoardEntryDto entry);
}
