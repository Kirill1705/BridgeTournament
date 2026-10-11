package thor.bridge_tournament.core.port.dto.tournament;

import thor.bridge_tournament.core.port.dto.UserDto;

import java.util.List;

public record TournamentEntryContextDto(boolean withMovement, List<UserDto> opponents) {
}
