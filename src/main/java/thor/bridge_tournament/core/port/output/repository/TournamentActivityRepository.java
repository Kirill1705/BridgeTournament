package thor.bridge_tournament.core.port.output.repository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface TournamentActivityRepository {
    List<Event> list(UUID tournamentId, Integer boardNumber, UUID entryId, String kind, Instant since,
                     long beforeEvent, int limit);
    void delivery(UUID entryId, UUID recipient, String channel, boolean delivered);

    record Event(long id, String time, String kind, Integer boardNumber, UUID entryId, UUID userId, String detail) {}
}
