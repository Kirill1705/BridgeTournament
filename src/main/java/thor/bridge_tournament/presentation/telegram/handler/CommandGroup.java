package thor.bridge_tournament.presentation.telegram.handler;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import thor.bridge_tournament.presentation.telegram.TelegramCommand;

@Getter
@RequiredArgsConstructor
public enum CommandGroup {
    GENERAL("Общие команды"),
    TOURNAMENT_PLAYER("Команды для игроков турнира"),
    TOURNAMENT_DIRECTOR("Команды для судей"),
    OUTSIDE_TOURNAMENT("Команды вне турнира");

    private final String title;

    public static CommandGroup of(TelegramCommand command) {
        return switch (command) {
            case JOIN, JOIN_WITHOUT_PARTNER, LEAVE, ADD_TOURNAMENT_ENTRY, ADD_ENTRY_OUTSIDE, HAND, RESTORE_HAND, MINIMAX, NEXT_ROUND, MOVEMENT_CARD,
                    TOURNAMENT_RESULTS, ADD_TEAM, LEAVE_TEAM, TEAM_RESULTS -> TOURNAMENT_PLAYER;
            case CREATE, ADD_TD, ADD_TOURNAMENT_PAIR, REMOVE_PLAYER, CHANGE_PLAYER, TDS, PLAYERS,
                    START_TOURNAMENT, CANCEL_TOURNAMENT_START, PRELIMINARY_RESULTS, FINISH_TOURNAMENT, ADD_TOURNAMENT_BOARD,
                    ADD_TOURNAMENT_ENTRY_BY_TD, MOVEMENT_CARD_BY_TD, ADD_PBN, REMOVE_ENTRY, TOURNAMENT_SETTINGS,
                    ADD_TEAM_BY_TD, REMOVE_TEAM_BY_TD -> TOURNAMENT_DIRECTOR;
            case ADD_BOARD, ADD_ENTRY, ADD_MOVEMENT, HAND_ID, CLEAR_DEAL, MINIMAX_ID -> OUTSIDE_TOURNAMENT;
            default -> GENERAL;
        };
    }
}
