package thor.bridge_tournament.presentation.telegram.handler;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
enum CommandGroup {
    GENERAL("Общие команды"),
    TOURNAMENT_PLAYER("Команды для игроков турнира"),
    TOURNAMENT_DIRECTOR("Команды для судей"),
    OUTSIDE_TOURNAMENT("Команды вне турнира");

    private final String title;

    static CommandGroup of(String command) {
        return switch (command) {
            case "join", "joinwithoutpartner", "leave", "addtournamententry", "nextround", "movementcard",
                    "tournamentresults", "tournamentprotocols", "personalresults" -> TOURNAMENT_PLAYER;
            case "create", "addtd", "addtournamentpair", "removeplayer", "changeplayer", "tds", "players",
                    "starttournament", "preliminaryresults", "finishtournament", "addtournamentboard",
                    "addtournamententrybytd", "movementcardbytd", "addpbn", "removeentry", "personalresultsbytd" -> TOURNAMENT_DIRECTOR;
            case "addboard", "addentry", "addmovement" -> OUTSIDE_TOURNAMENT;
            default -> GENERAL;
        };
    }
}
