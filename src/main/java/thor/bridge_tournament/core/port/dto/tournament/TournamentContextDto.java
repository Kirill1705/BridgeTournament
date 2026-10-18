package thor.bridge_tournament.core.port.dto.tournament;

import thor.bridge_tournament.core.domain.tournament.TournamentStatus;

import java.util.UUID;

public record TournamentContextDto(UUID id, TournamentStatus status, boolean withMovement) {
}
