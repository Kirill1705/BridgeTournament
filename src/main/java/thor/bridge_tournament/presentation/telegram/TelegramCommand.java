package thor.bridge_tournament.presentation.telegram;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

public enum TelegramCommand {
    START, HELP, REGISTER, CANCEL, SETTINGS,
    CREATE, JOIN, JOIN_WITHOUT_PARTNER, LEAVE,
    ADD_TOURNAMENT_ENTRY, ADD_ENTRY_OUTSIDE, FIX, HAND, HAND_ID, CLEAR_DEAL, RESTORE_HAND, VIEW_BOARD, MINIMAX, MINIMAX_ID, NEXT_ROUND, MOVEMENT_CARD,
    TOURNAMENT_RESULTS, TOURNAMENT_SETTINGS,
    ADD_TEAM, ADD_TEAM_BY_TD, LEAVE_TEAM, REMOVE_TEAM_BY_TD, TEAM_RESULTS,
    ADD_TD, ADD_TOURNAMENT_PAIR, REMOVE_PLAYER, CHANGE_PLAYER,
    START_TOURNAMENT, CANCEL_TOURNAMENT_START, PRELIMINARY_RESULTS, FINISH_TOURNAMENT,
    ADD_TOURNAMENT_BOARD, ADD_TOURNAMENT_ENTRY_BY_TD, MOVEMENT_CARD_BY_TD,
    REMOVE_ENTRY, ADD_PBN, TDS, PLAYERS, CURRENT,
    ADD_BOARD, ADD_ENTRY, ADD_MOVEMENT, REGISTER_USER, LINK_TG;

    public String getName() {
        return name().replace("_", "").toLowerCase(Locale.ROOT);
    }

    public boolean matches(String command) {
        return getName().equalsIgnoreCase(command);
    }

    public boolean isTeamCommand() {
        return switch (this) {
            case ADD_TEAM, ADD_TEAM_BY_TD, LEAVE_TEAM, REMOVE_TEAM_BY_TD, TEAM_RESULTS -> true;
            default -> false;
        };
    }

    public static Optional<TelegramCommand> fromName(String name) {
        return Arrays.stream(values()).filter(command -> command.matches(name)).findFirst();
    }
}
