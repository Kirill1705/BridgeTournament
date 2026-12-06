package thor.bridge_tournament.core.port.input;

import java.util.UUID;

/** Requests a background calculation; completion or failure is sent to the command author. */
public interface BoardMinimaxService {
    void calculate(UUID userId, UUID tournamentId, int boardNumber);

    void calculate(UUID userId, int boardId);
    void calculate(UUID userId, UUID tournamentId, int boardNumber, UUID jobId);
    void calculate(UUID userId, int boardId, UUID jobId);
}
