package thor.bridge_tournament.core.port.input;

import java.util.UUID;

public interface BoardDealService {
    int addPbn(UUID tdId, String pbn);
}
