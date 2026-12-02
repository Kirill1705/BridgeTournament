package thor.bridge_tournament.core.port.output;

import java.util.List;
import java.util.UUID;

public interface HandPhotoArchive {
    void capture(UUID requestId, byte[] photo, String prediction, boolean incomplete);

    void accept(UUID requestId, String confirmedHand, List<String> confirmedCards);

    void discard(UUID requestId);
}
