package thor.bridge_tournament.core.port.dto.tournament;

public record CurrentTournamentsDto(TournamentDetails playerTournament, TournamentDetails directorTournament) {
    public record TournamentDetails(TournamentDto tournament, TournamentPlayers players) {}
}
