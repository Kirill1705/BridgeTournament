package thor.bridge_tournament.core.port.dto.tournament;

import thor.bridge_tournament.core.port.dto.UserDto;

import java.util.List;
import java.util.UUID;

public record TournamentPlayers(List<UserDto> playersWithOutPair, List<PairDto> pairs, UUID tournamentId) {
    public TournamentPlayers(List<UserDto> playersWithOutPair, List<PairDto> pairs) {
        this(playersWithOutPair, pairs, null);
    }
}
