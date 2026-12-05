package thor.bridge_tournament.core.port.dto.tournament;

import thor.bridge_tournament.core.port.dto.UserDto;

import java.util.List;
import java.util.UUID;

public record TournamentTeamDto(UUID id, String name, PairDto firstPair, PairDto secondPair) {
    public List<UserDto> players() {
        return List.of(firstPair.firstPlayer(), firstPair.secondPlayer(),
                secondPair.firstPlayer(), secondPair.secondPlayer());
    }
}
