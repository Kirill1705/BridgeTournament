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

    /** Sends only the HTML protocol with its score caption. */
    void sendProtocol(UUID userId, PairBoardResult result);

    /** Sends the entry details and raw score with confirm/reject actions, without a protocol. */
    void requestConfirmation(UUID userId, PairBoardResult result);

    /** Sends the entry details followed by the HTML protocol with its score caption. */
    void sendFullResult(UUID userId, PairBoardResult result);

    void sendRejection(UUID userId, BoardEntryDto entry);
}
