package thor.bridge_tournament.localapi;

public final class ApiPaths {
    public static final String ROOT = "/api";
    public static final String ADMIN = ROOT + "/admin";
    public static final String ME = ROOT + "/me";
    public static final String USERS = "/users";
    public static final String BY_SURNAME = "/by-surname";
    public static final String BY_USERNAME = "/by-username";
    public static final String TOURNAMENTS = ROOT + "/tournaments";
    public static final String CURRENT = "/current";
    public static final String PLAYER = "/player";
    public static final String DIRECTOR = "/director";
    public static final String DIRECTORS = "/directors";
    public static final String TEAMS = "/teams";
    public static final String MEETINGS = "/meetings";
    public static final String PLAYERS = "/players";
    public static final String CURRENT_TOURNAMENT = TOURNAMENTS + CURRENT;
    public static final String DIRECTOR_TOURNAMENT = CURRENT_TOURNAMENT + DIRECTOR;
    public static final String BOARDS = "/boards";
    public static final String ENTRIES = "/entries";
    public static final String BOARD_ID = "/{boardId}";
    public static final String BOARD_NUMBER = "/{boardNumber}";
    public static final String PLAYER_ID = "/{playerId}";
    public static final String TOURNAMENT_ID = "/{tournamentId}";
    public static final String TEAM_ID = "/{teamId}";
    public static final String USER_ID = "/{userId}";
    public static final String PROTOCOL = "/protocol";
    public static final String RESULTS = "/results";
    public static final String DEAL = "/deal";
    public static final String HAND = DEAL + "/hands/{direction}";
    public static final String HAND_RESOLUTION = "/resolution";
    public static final String RECOGNITION = "/recognition";
    public static final String RESTORE = DEAL + "/restore";
    public static final String MINIMAX = "/minimax";
    public static final String SETTINGS = "/settings";
    public static final String SETTING_KEY = "/{key}";
    public static final String MOVEMENTS = "/movements";
    public static final String PROFILE = "/profile";
    public static final String CLEAR_PREVIEW = "/clear-preview";
    public static final String BINDING = "/binding";
    public static final String DEFAULT_PROVIDER = "TELEGRAM";

    private ApiPaths() {}
}
