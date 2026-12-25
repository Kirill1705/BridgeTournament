package thor.bridge_tournament.core.port.output;

import java.util.UUID;

public interface ConfirmationSender {
    record DirectorInvitation(UUID tournamentId, String name, UUID directorId) {}

    void inviteDirector(DirectorInvitation invitation);

    void oddNumberOfPlayers(UUID userId, String tournamentName);
}
