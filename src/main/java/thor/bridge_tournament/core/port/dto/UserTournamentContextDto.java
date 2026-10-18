package thor.bridge_tournament.core.port.dto;

import thor.bridge_tournament.core.port.dto.tournament.TournamentContextDto;

import java.util.UUID;

public record UserTournamentContextDto(UUID userId, TournamentContextDto playerTournament, TournamentContextDto directorTournament) {
    public static UserTournamentContextDto unregistered() {
        return new UserTournamentContextDto(null, null, null);
    }
}
