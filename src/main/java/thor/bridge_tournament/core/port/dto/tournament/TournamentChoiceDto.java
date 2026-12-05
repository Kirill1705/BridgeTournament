package thor.bridge_tournament.core.port.dto.tournament;

import java.util.UUID;

public record TournamentChoiceDto(UUID id, String name, boolean director) {}
