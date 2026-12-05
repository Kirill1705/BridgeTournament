package thor.bridge_tournament.core.exception;

import lombok.Getter;

import java.util.UUID;

@Getter
public class TournamentNotFoundException extends ResourceNotFoundException {
    private final UUID userId;
    private final Role role;

    public TournamentNotFoundException(UUID userId) {
        this(userId, Role.ANY);
    }

    public TournamentNotFoundException(UUID userId, Role role) {
        super("No current " + role + " tournament for " + userId);
        this.userId = userId;
        this.role = role;
    }

    public enum Role { ANY, PLAYER, DIRECTOR }
}
