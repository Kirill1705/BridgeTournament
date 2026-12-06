package thor.bridge_tournament.core.port.dto.tournament;

public record TournamentStartOptionsDto(TournamentPlayers players, boolean withMovement, int teams) {}
