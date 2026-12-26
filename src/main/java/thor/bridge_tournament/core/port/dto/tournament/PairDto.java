package thor.bridge_tournament.core.port.dto.tournament;

import thor.bridge_tournament.core.port.dto.UserDto;

import java.util.UUID;

public record PairDto(UUID id, UserDto firstPlayer, UserDto secondPlayer) {
    public boolean hasPlayer(UUID playerId) {
        return firstPlayer.id().equals(playerId) || secondPlayer.id().equals(playerId);
    }

    public boolean matches(UUID first, UUID second) {
        return firstPlayer.id().equals(first) && secondPlayer.id().equals(second)
                || firstPlayer.id().equals(second) && secondPlayer.id().equals(first);
    }
}
