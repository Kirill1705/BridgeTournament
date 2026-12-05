package thor.bridge_tournament.core.port.output;

import java.io.InputStream;
import java.util.List;
import java.util.UUID;

public interface HandPhotoArchive {
    void capture(UUID requestId, InputStream photo);

    void recordRecognition(UUID requestId, Outcome outcome, String prediction);

    void accept(UUID requestId, String confirmedHand, List<String> confirmedCards);

    void discard(UUID requestId);

    public enum Outcome { RECOGNIZED, INCOMPLETE, FAILED }
}
