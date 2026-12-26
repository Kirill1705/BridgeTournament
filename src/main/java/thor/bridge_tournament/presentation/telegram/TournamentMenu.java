package thor.bridge_tournament.presentation.telegram;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.port.dto.UserTournamentContextDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentContextDto;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static thor.bridge_tournament.presentation.telegram.TelegramCommand.*;

@Getter
@RequiredArgsConstructor
public enum TournamentMenu {
    PLAYER_MOVEMENT(MOVEMENT, "Моё движение"),
    DIRECTOR_MOVEMENT(MOVEMENT_BY_TD, "Управление движением"),
    RESULTS(ENTRIES_BY_TD, "Управление результатами"),
    PLAYERS(PLAYERS_BY_TD, "Участники и судьи"),
    DEALS(BOARDS, "Сдачи"),
    REGISTRATION(PARTICIPATION, "Запись в турниры"),
    DIRECTOR(TOURNAMENT, "Управление турниром"),
    STATUS(TOURNAMENT_STATUS, "Создание и статус"),
    DIRECTOR_DEALS(BOARDS_BY_TD, "Сдачи турнира"),
    PLAYER_TEAMS(TEAMS, "Моя команда"),
    DIRECTOR_TEAMS(TEAMS_BY_TD, "Управление командами"),
    REPORTS(TOURNAMENT_RESULTS, "Результаты турнира"),
    ACCOUNT(PROFILE, "Профиль"),
    PERSONAL_MOVEMENTS(MY_MOVEMENTS, "Движения");

    private static final List<TournamentMenu> DIRECTOR_SECTIONS =
            List.of(STATUS, DIRECTOR_MOVEMENT, RESULTS, PLAYERS, DIRECTOR_TEAMS, DIRECTOR_DEALS);

    private static final Set<TelegramCommand> SUBCOMMANDS = Set.of(
            TOURNAMENT_SETTINGS,
            MOVEMENT_CARD, NEXT_ROUND, VIEW_MEETING, MOVEMENT_CARD_BY_TD, VIEW_MOVEMENT_BY_TD, PLAN_MOVEMENT, CLEAR_MOVEMENT, ADD_MEETING, REMOVE_MEETING, SWAP_PAIRS,
            ADD_TOURNAMENT_ENTRY_BY_TD, REMOVE_ENTRY, SWAP_AXES,
            ADD_TOURNAMENT_PAIR, REMOVE_PLAYER, TelegramCommand.PLAYERS, ADD_TD, CHANGE_PLAYER, TDS, DETACH_DIRECTOR_TOURNAMENT,
            ADD_TOURNAMENT_ENTRY, ADD_ENTRY_OUTSIDE, ADD_ENTRY, HAND, RESTORE_HAND, VIEW_BOARD, CLEAR_DEAL, FIX, MINIMAX, ADD_PBN, ADD_TOURNAMENT_BOARD,
            CLEAR_TOURNAMENT_DEALS,
            JOIN, JOIN_WITHOUT_PARTNER, LEAVE, DETACH_PLAYER_TOURNAMENT,
            CREATE, START_TOURNAMENT, CANCEL_TOURNAMENT_START, PRELIMINARY_RESULTS, FINISH_TOURNAMENT,
            ADD_TEAM, LEAVE_TEAM, ADD_TEAM_BY_TD, REMOVE_TEAM_BY_TD, PAIR_RESULTS, TEAM_RESULTS,
            REGISTER, SETTINGS, EDIT_PROFILE, CHANGE_TELEGRAM_ACCOUNT, MCP_AGENT_GUIDE, LIST_MY_MOVEMENTS);

    private final TelegramCommand command;
    private final String description;

    public static boolean isSubcommand(TelegramCommand command) {
        return SUBCOMMANDS.contains(command) || nestedSection(command).isPresent();
    }

    public static boolean isMenu(TelegramCommand command) {
        return Arrays.stream(values()).anyMatch(menu -> menu.command == command);
    }

    public static Optional<TournamentMenu> nestedSection(TelegramCommand command) {
        if (command == MY_MOVEMENTS) return Optional.of(PERSONAL_MOVEMENTS);
        return DIRECTOR_SECTIONS.stream().filter(section -> section.command == command).findFirst();
    }

    public List<TelegramCommand> actions(UserTournamentContextDto context) {
        TournamentContextDto player = context.playerTournament();
        TournamentContextDto director = context.directorTournament();
        if (context.userId() == null) {
            return switch (this) {
                case DEALS -> List.of(VIEW_BOARD);
                case ACCOUNT -> List.of(REGISTER, MCP_AGENT_GUIDE);
                default -> List.of();
            };
        }
        return switch (this) {
            case PLAYER_MOVEMENT -> movementActions(player, director);
            case DIRECTOR_MOVEMENT -> director == null ? List.of()
                    : director.status() == TournamentStatus.FINISHED ? List.of(VIEW_MOVEMENT_BY_TD, MOVEMENT_CARD_BY_TD)
                    : List.of(PLAN_MOVEMENT, CLEAR_MOVEMENT, ADD_MEETING, REMOVE_MEETING, SWAP_PAIRS, VIEW_MOVEMENT_BY_TD, MOVEMENT_CARD_BY_TD);
            case RESULTS -> director == null ? List.of() : switch (director.status()) {
                case CREATED -> director.hasSchedule() ? List.of(SWAP_AXES) : List.of();
                case STARTED, PRELIMINARY_RESULTS -> List.of(ADD_TOURNAMENT_ENTRY_BY_TD, REMOVE_ENTRY, SWAP_AXES);
                case FINISHED -> List.of(ADD_TOURNAMENT_ENTRY_BY_TD);
            };
            case PLAYERS -> director == null ? List.of()
                    : director.status() == TournamentStatus.FINISHED ? List.of(TelegramCommand.PLAYERS, TDS, DETACH_DIRECTOR_TOURNAMENT)
                    : List.of(ADD_TOURNAMENT_PAIR, REMOVE_PLAYER, CHANGE_PLAYER, TelegramCommand.PLAYERS, ADD_TD, TDS, DETACH_DIRECTOR_TOURNAMENT);
            case DEALS -> boardActions(context, BoardLookupMode.TOURNAMENT_NUMBER);
            case REGISTRATION -> registrationActions(player);
            case DIRECTOR -> directorActions(context);
            case STATUS -> statusActions(director);
            case DIRECTOR_DEALS -> director == null ? List.of() : director.status() == TournamentStatus.FINISHED
                    ? List.of(ADD_TOURNAMENT_BOARD, ADD_PBN) : List.of(ADD_TOURNAMENT_BOARD, ADD_PBN, CLEAR_TOURNAMENT_DEALS);
            case PLAYER_TEAMS -> playerTeamActions(player);
            case DIRECTOR_TEAMS -> directorTeamActions(director);
            case REPORTS -> reportsActions(context);
            case ACCOUNT -> List.of(SETTINGS, EDIT_PROFILE, CHANGE_TELEGRAM_ACCOUNT, MY_MOVEMENTS, MCP_AGENT_GUIDE);
            case PERSONAL_MOVEMENTS -> List.of(ADD_MY_MOVEMENT, LIST_MY_MOVEMENTS);
        };
    }

    private static List<TelegramCommand> movementActions(TournamentContextDto player, TournamentContextDto director) {
        if (player != null && player.hasSchedule()) {
            return open(player) ? List.of(MOVEMENT_CARD, NEXT_ROUND, VIEW_MEETING) : List.of(MOVEMENT_CARD, VIEW_MEETING);
        }
        return director != null && director.hasSchedule() ? List.of(VIEW_MEETING) : List.of();
    }

    public static List<TelegramCommand> boardActions(UserTournamentContextDto context, BoardLookupMode mode) {
        if (context.userId() == null) return List.of(VIEW_BOARD);
        TournamentContextDto player = context.playerTournament();
        List<TelegramCommand> actions = new ArrayList<>();
        if (mode == BoardLookupMode.INTERNAL_ID) {
            actions.add(ADD_ENTRY);
        } else if (open(player)) {
            actions.add(ADD_TOURNAMENT_ENTRY);
            if (player.hasSchedule()) actions.add(ADD_ENTRY_OUTSIDE);
        }
        actions.addAll(List.of(HAND, RESTORE_HAND));
        if (mode == BoardLookupMode.INTERNAL_ID || player != null || context.directorTournament() != null) actions.add(VIEW_BOARD);
        actions.addAll(List.of(CLEAR_DEAL, FIX, MINIMAX));
        return actions;
    }

    private static List<TelegramCommand> directorActions(UserTournamentContextDto context) {
        List<TelegramCommand> actions = new ArrayList<>();
        for (TournamentMenu section : DIRECTOR_SECTIONS) {
            if (!section.actions(context).isEmpty()) actions.add(section.command);
        }
        if (context.directorTournament() != null) actions.add(TOURNAMENT_SETTINGS);
        return actions;
    }

    private static List<TelegramCommand> registrationActions(TournamentContextDto player) {
        List<TelegramCommand> actions = new ArrayList<>(List.of(JOIN, JOIN_WITHOUT_PARTNER));
        if (player != null && (player.status() == TournamentStatus.CREATED || open(player) && !player.hasSchedule())) {
            actions.add(LEAVE);
        }
        if (player != null) actions.add(DETACH_PLAYER_TOURNAMENT);
        return actions;
    }

    private static List<TelegramCommand> statusActions(TournamentContextDto director) {
        if (director == null) return List.of(CREATE);
        return switch (director.status()) {
            case CREATED -> List.of(CREATE, START_TOURNAMENT);
            case STARTED -> List.of(CREATE, PRELIMINARY_RESULTS);
            case PRELIMINARY_RESULTS -> List.of(CREATE, FINISH_TOURNAMENT);
            case FINISHED -> List.of(CREATE);
        };
    }

    private static List<TelegramCommand> playerTeamActions(TournamentContextDto player) {
        return player != null && player.canChangeTeams() && player.hasPair() && player.status() != TournamentStatus.FINISHED
                ? List.of(ADD_TEAM, LEAVE_TEAM) : List.of();
    }

    private static List<TelegramCommand> directorTeamActions(TournamentContextDto director) {
        if (director == null || !director.supportsTeams()) return List.of();
        return director.status() == TournamentStatus.FINISHED ? List.of(ADD_TEAM_BY_TD) : List.of(ADD_TEAM_BY_TD, REMOVE_TEAM_BY_TD);
    }

    private static List<TelegramCommand> reportsActions(UserTournamentContextDto context) {
        if (reportTournamentIds(context, PAIR_RESULTS).isEmpty()) return List.of();
        return reportTournamentIds(context, TEAM_RESULTS).isEmpty() ? List.of(PAIR_RESULTS) : List.of(PAIR_RESULTS, TEAM_RESULTS);
    }

    public static List<UUID> reportTournamentIds(UserTournamentContextDto context, TelegramCommand report) {
        if (context.userId() == null) return List.of();
        boolean teamReport = report == TEAM_RESULTS;
        TournamentContextDto player = context.playerTournament();
        TournamentContextDto director = context.directorTournament();
        List<UUID> tournamentIds = new ArrayList<>(2);
        if (player != null && (player.status() == TournamentStatus.PRELIMINARY_RESULTS || player.status() == TournamentStatus.FINISHED)
                && (!teamReport || player.teamsEnabled())) {
            tournamentIds.add(player.id());
        }
        if (director != null && (!teamReport || director.teamsEnabled()) && !tournamentIds.contains(director.id())) {
            tournamentIds.add(director.id());
        }
        return tournamentIds;
    }

    private static boolean open(TournamentContextDto tournament) {
        return tournament != null && (tournament.status() == TournamentStatus.STARTED
                || tournament.status() == TournamentStatus.PRELIMINARY_RESULTS);
    }
}
