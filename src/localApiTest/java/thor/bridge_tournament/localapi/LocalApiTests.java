package thor.bridge_tournament.localapi;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import thor.bridge_tournament.BridgeTournamentApplication;
import thor.bridge_tournament.core.domain.card.Hand;
import thor.bridge_tournament.core.port.dto.board.BoardAnalysisRequestDto;
import thor.bridge_tournament.core.port.dto.board.DoubleDummyDto;
import thor.bridge_tournament.core.port.dto.board.DoubleDummyDto.TricksDto;
import thor.bridge_tournament.core.port.input.BoardAnalysisService;
import thor.bridge_tournament.core.port.output.BoardAnalysisCalculator;
import thor.bridge_tournament.presentation.telegram.HandPhotos;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ActiveProfiles({"test", LocalApiApplication.PROFILE})
@SpringBootTest(classes = BridgeTournamentApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "bridge.local-api.accounts[0].name=player",
                "bridge.local-api.accounts[0].user-id=" + LocalApiTests.PLAYER,
                "bridge.local-api.accounts[0].password=" + LocalApiTests.PASSWORD,
                "bridge.local-api.accounts[1].name=judge",
                "bridge.local-api.accounts[1].user-id=" + LocalApiTests.JUDGE,
                "bridge.local-api.accounts[1].password=" + LocalApiTests.PASSWORD,
                "bridge.local-api.accounts[2].name=admin",
                "bridge.local-api.accounts[2].user-id=" + LocalApiTests.ADMIN,
                "bridge.local-api.accounts[2].password=" + LocalApiTests.PASSWORD,
                "bridge.local-api.accounts[2].admin=true"
        })
public class LocalApiTests {
    public static final String PLAYER = "00000000-0000-0000-0000-000000000001";
    public static final String JUDGE = "00000000-0000-0000-0000-000000000002";
    public static final String ADMIN = "00000000-0000-0000-0000-000000000003";
    public static final String PASSWORD = "local-api-test-password";
    private static final String PARTNER = "00000000-0000-0000-0000-000000000004";
    private static final String OTHER_FIRST = "00000000-0000-0000-0000-000000000005";
    private static final String OTHER_SECOND = "00000000-0000-0000-0000-000000000006";
    private static final String TOURNAMENTS = "/api/tournaments";
    private static final String CURRENT = TOURNAMENTS + "/current";
    private static final String DIRECTOR = CURRENT + "/director";
    private static final String PLAYER_TEAM = CURRENT + "/player/team";
    private static final String DIRECTOR_TEAMS = DIRECTOR + "/teams";
    private static final String BOARDS = "/api/boards";
    private static final String ADMIN_USERS = "/api/admin/users";
    private static final String IDENTITIES = "/api/admin/identities";
    private static final String MINIMAX = "/minimax";
    private static final String RECOGNITION = "/recognition";
    private static final String JOB_ID = "jobId";
    private static final String STATE = "state";
    private static final String NS_PAIR_ID = "nsPairId";
    private static final String EW_PAIR_ID = "ewPairId";
    private static final String ME = "/api/me";
    private static final String PROFILE = ME + "/profile";
    private static final String MY_MOVEMENTS = ME + "/movements";
    private static final String SCHEDULE = DIRECTOR + "/schedule";
    private static final String MEETINGS = SCHEDULE + "/meetings";
    private static final String CLEAR = SCHEDULE + "/clear";
    private static final String TEMPLATE = SCHEDULE + "/template";
    private static final String START = DIRECTOR + "/start";
    private static final String PLAYER_PATH = CURRENT + "/player";
    private static final String ENTRY_OPTIONS = DIRECTOR + "/entry-options";
    private static final String BOARD_ONE = CURRENT + "/boards/1";
    private static final String PROTOCOL = "/protocol";
    private static final String DEAL = "/deal";
    private static final String HAND = DEAL + "/hands/N";
    private static final String DEALS = DIRECTOR + "/boards/deals";
    private static final String CLEAR_PREVIEW = "/clear-preview";
    private static final String CONFIRMATION = "confirmation";
    private static final String TOURNAMENT_ID = "tournamentId";
    private static final String TOURNAMENT_QUERY = "?" + TOURNAMENT_ID + "=";
    private static final String WITH_MOVEMENT = "withMovement";
    private static final String OUTSIDE = "?outsideMovement=true";
    private static final String NORTH_HAND = "{\"hand\":\"AKQJT98765432...\"}";
    private static final String TEAM_SETTING = DIRECTOR + "/settings/TEAMS_ENABLED";
    private static final String TEAM_RESULTS = CURRENT + "/team-results";
    private static final String REGISTER_PAIR = DIRECTOR + "/pairs/with-registration";
    private static final String DIAGNOSTICS = "/boards/1/team-diagnostics";
    private static final String CATALOG = SCHEDULE + "/templates" + TOURNAMENT_QUERY;
    private static final String ENABLED = "{\"value\":\"true\"}";
    private static final String FREE_ENTRY = """
            {"entry":{"contract":"pass","result":0},"opponentId":"%s","pairSide":"NS"}
            """;
    private static final String POST = "POST";
    private static final String PUT = "PUT";
    private static final String DELETE = "DELETE";
    private static final String JUDGE_LOGIN = "judge";
    private static final String PLAYER_LOGIN = "player";
    private static final String ADMIN_LOGIN = "admin";
    private final HttpClient http = HttpClient.newHttpClient();
    @Autowired private JdbcTemplate database;
    @Autowired private ObjectMapper json;
    @Autowired private ApplicationContext application;
    @Autowired private BoardAnalysisService analysis;
    @MockitoBean private BoardAnalysisCalculator calculator;
    @MockitoBean private HandPhotos photos;
    @LocalServerPort private int port;

    @BeforeEach
    public void seedAccounts() {
        for (String id : List.of(PLAYER, JUDGE, ADMIN, PARTNER, OTHER_FIRST, OTHER_SECOND)) {
            database.update("""
                    INSERT INTO users (id, created_at, updated_at, name, surname)
                    VALUES (?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 'Тестовый', 'Игрок') ON CONFLICT DO NOTHING
                    """, UUID.fromString(id));
        }
    }

    @Test
    public void httpBasicAuthenticatesConfiguredUuidAndProtectsWritesAndAdminOperations() throws Exception {
        HttpResponse<String> unauthorized = get(ME, null);
        assertProblem(401, unauthorized);
        assertTrue(unauthorized.headers().firstValue("WWW-Authenticate").orElseThrow().startsWith("Basic"));
        assertEquals(PLAYER, expect(200, get(ME, PLAYER_LOGIN)).path("userId").asString());
        assertFalse(application.containsBean("telegramClient"));
        assertFalse(application.containsBean("telegramBotMainClass"));

        assertProblem(403, get(ADMIN_USERS, PLAYER_LOGIN));
        assertProblem(403, send(POST, BOARDS, PLAYER_LOGIN, "{\"number\": 1}", null));
        Csrf admin = csrf(ADMIN_LOGIN);
        String profile = "{\"name\":\"Новый\",\"surname\":\"Игрок\"}";
        assertFalse(expect(201, send(POST, ADMIN_USERS, ADMIN_LOGIN, profile, admin)).path("id").asString().isBlank());
        assertProblem(400, send(POST, BOARDS, ADMIN_LOGIN, "{\"number\": 0}", admin));
        assertProblem(404, get(BOARDS + "/2147483647/protocol", PLAYER_LOGIN));
        assertProblem(404, get(TOURNAMENTS + "/" + UUID.randomUUID() + "/registration-players", PLAYER_LOGIN));
    }

    @Test
    public void currentTournamentPreservesRolesAndConfirmationSnapshot() throws Exception {
        Csrf judge = csrf(JUDGE_LOGIN);
        Csrf player = csrf(PLAYER_LOGIN);
        String tournamentInput = "{\"name\":\"Командник API\",\"countType\":\"IMP\"}";
        expect(201, send(POST, TOURNAMENTS, JUDGE_LOGIN, tournamentInput, judge));
        JsonNode tournament = expect(200, get(CURRENT, JUDGE_LOGIN)).path("directorTournament").path("tournament");
        assertEquals(JUDGE, tournament.path("ownerId").asString());
        String tournamentId = tournament.path("id").asString();
        addPair(judge, PLAYER, PARTNER);
        addPair(judge, OTHER_FIRST, OTHER_SECOND);
        assertProblem(403, get(CURRENT + "/results", PLAYER_LOGIN));
        assertProblem(409, get(PLAYER_TEAM + "/registration-options", PLAYER_LOGIN));
        JsonNode earlyFinish = expect(409, send(POST, DIRECTOR + "/finish", JUDGE_LOGIN, null, judge));
        assertEquals("Сначала запустите турнир, затем опубликуйте предварительные результаты.",
                earlyFinish.path("detail").asString());
        expect(204, send(PUT, TEAM_SETTING, JUDGE_LOGIN, ENABLED, judge));

        JsonNode options = expect(200, get(PLAYER_TEAM + "/registration-options", PLAYER_LOGIN));
        String first = options.path("ownPairId").asString();
        String second = options.path("pairs").get(0).path("id").asString();
        String team = """
                {"tournamentId":"%s","firstPairId":"%s","secondPairId":"%s","name":"Первая"}
                """.formatted(tournamentId, first, second);
        expect(204, send(POST, PLAYER_TEAM, PLAYER_LOGIN, team, player));
        HttpResponse<String> conflict = send(POST, DIRECTOR_TEAMS, JUDGE_LOGIN, team, judge);
        assertProblem(409, conflict);
        String previousTeamId = json.readTree(conflict.body()).path("teams").get(0).path("id").asString();
        String confirmed = """
                {"tournamentId":"%s","firstPairId":"%s","secondPairId":"%s","name":"Новая","confirmedTeamIds":["%s"]}
                """.formatted(tournamentId, first, second, previousTeamId);
        expect(204, send(POST, DIRECTOR_TEAMS, JUDGE_LOGIN, confirmed, judge));
        JsonNode report = expect(200, get(TEAM_RESULTS + "?scoring=MP", JUDGE_LOGIN));
        assertEquals("MP", report.path("tournament").path("countType").asString());
        assertEquals("Новая", report.path("teams").get(0).path("name").asString());
        addPair(judge, JUDGE, ADMIN);
        expect(204, send(POST, START, JUDGE_LOGIN, null, judge));
        JsonNode result = expect(201, send(POST, PLAYER_PATH + "/boards/1/entries", PLAYER_LOGIN,
                FREE_ENTRY.formatted(ADMIN), player));
        JsonNode teamProtocol = result.path("teamProtocol");
        assertEquals("Новая", teamProtocol.path("teamName").asString());
        assertEquals(result.path("entryId"), teamProtocol.path("ownTable").path("entry").path("id"));
        assertEquals(teamProtocol, expect(200, get(BOARD_ONE + PROTOCOL, PLAYER_LOGIN)).path("teamProtocol"));
        String tournamentPath = TOURNAMENTS + "/" + tournamentId;
        assertEquals(1, expect(200, get(tournamentPath + "/teams", PLAYER_LOGIN)).size());
        assertEquals(1, expect(200, get(tournamentPath + "/players", PLAYER_LOGIN)).path("pairs").size());
        assertEquals(1, expect(200, get(tournamentPath + "/directors", PLAYER_LOGIN)).size());
        assertFalse(expect(200, get(tournamentPath + "/settings", PLAYER_LOGIN)).isEmpty());
        assertProblem(403, get(tournamentPath + DIAGNOSTICS, PLAYER_LOGIN));
    }

    @Test
    public void teamMovementDoesNotOverrideDisabledTeamReports() throws Exception {
        Csrf judge = csrf(JUDGE_LOGIN);
        String id = tournamentWithPairs(judge);
        String pair = """
                {"tournamentId":"%s","first":{"profile":{"name":"Лев","surname":"Иванов"}},
                 "second":{"profile":{"name":"Ольга","surname":"Петрова"}}}
                """.formatted(id);
        for (int index = 0; index < 2; index++) {
            expect(201, send(POST, REGISTER_PAIR, JUDGE_LOGIN, pair, judge));
        }
        expect(204, send(PUT, TEAM_SETTING, JUDGE_LOGIN, ENABLED, judge));
        JsonNode pairs = expect(200, get(SCHEDULE, JUDGE_LOGIN)).path("pairs");
        for (int index = 0; index < 4; index += 2) {
            String team = """
                    {"tournamentId":"%s","firstPairId":"%s","secondPairId":"%s","name":"Команда %d"}
                    """.formatted(id, pairs.get(index).path("id").asString(), pairs.get(index + 1).path("id").asString(), index);
            expect(204, send(POST, DIRECTOR_TEAMS, JUDGE_LOGIN, team, judge));
        }
        String template = """
                {"type":"team_round_robin","roundsCount":2,"pairsCount":4,"description":"Командный API","body":[
                 {"ns":1,"ew":3,"boardSetNumber":1,"roundNumber":1,"tableNumber":0},
                 {"ns":4,"ew":2,"boardSetNumber":1,"roundNumber":2,"tableNumber":0}]}
                """;
        expect(201, send(POST, "/api/admin/movements", ADMIN_LOGIN, template, csrf(ADMIN_LOGIN)));
        JsonNode catalog = expect(200, get(CATALOG + id + "&boardCount=1", JUDGE_LOGIN));
        String templateId = catalog.valueStream().filter(item -> "Командный API".equals(item.path("description").asString()))
                .findFirst().orElseThrow().path("id").asString();
        ObjectNode input = json.createObjectNode().put(TOURNAMENT_ID, id).put("templateId", templateId).put("boardCount", 1);
        apply(TEMPLATE, input, plan(TEMPLATE, input, judge), judge);
        assertTrue(scheduledBoards().get(0).path("placement").path("team").asBoolean());
        expect(200, get(TEAM_RESULTS + TOURNAMENT_QUERY + id, JUDGE_LOGIN));
        String diagnostics = TOURNAMENTS + "/" + id + DIAGNOSTICS;
        expect(200, get(diagnostics, JUDGE_LOGIN));
        expect(204, send(PUT, TEAM_SETTING, JUDGE_LOGIN, "{\"value\":\"false\"}", judge));
        assertProblem(409, get(TEAM_RESULTS, JUDGE_LOGIN));
        assertProblem(409, get(diagnostics, JUDGE_LOGIN));
        expect(200, get(CURRENT + "/results" + TOURNAMENT_QUERY + id, JUDGE_LOGIN));
        assertProblem(409, get(CURRENT + "/results/report" + TOURNAMENT_QUERY + UUID.randomUUID(), JUDGE_LOGIN));
    }

    @Test
    public void boardProtocolsEncodeScoredEntriesAsJsonObjects() throws Exception {
        Csrf player = csrf(PLAYER_LOGIN);
        String boardId = expect(201, send(POST, BOARDS, PLAYER_LOGIN, "{\"number\": 1}", player)).path("id").asString();
        JsonNode result = expect(201, send(POST, BOARDS + "/" + boardId + "/entries/mp", PLAYER_LOGIN,
                "{\"contract\": \"pass\", \"result\": 0}", player));
        String entryId = result.path("entryId").asString();
        JsonNode protocol = expect(200, get(BOARDS + "/" + boardId + PROTOCOL, PLAYER_LOGIN));
        assertEquals(entryId, protocol.path("entries").get(0).path("entry").path("id").asString());
        assertEquals(50, protocol.path("entries").get(0).path("points").asInt());
        int staleRevision = result.path("entry").path("revision").asInt() + 1;
        assertProblem(409, send(PUT, "/api/entries/last/" + entryId, PLAYER_LOGIN,
                "{\"revision\":%d,\"entry\":{\"contract\":\"pass\",\"result\":0}}".formatted(staleRevision), player));
    }

    @Test
    public void localProfileUsesOnlyAuthenticatedUuidAndTheSameFieldRulesAsTelegram() throws Exception {
        Csrf player = csrf(PLAYER_LOGIN);
        HttpResponse<String> profile = get(PROFILE, PLAYER_LOGIN);
        assertDoesNotThrow(() -> UUID.fromString(profile.headers().firstValue("X-Operation-Id").orElseThrow()));
        assertEquals(PLAYER, expect(200, profile).path("id").asString());
        String update = "{\"value\":\"Иван\",\"userId\":\"%s\"}".formatted(JUDGE);
        assertEquals(PLAYER, expect(200, send(PUT, PROFILE + "/NAME", PLAYER_LOGIN, update, player)).path("id").asString());
        assertEquals("Иван", expect(200, get(PROFILE, PLAYER_LOGIN)).path("name").asString());
        assertEquals("Тестовый", expect(200, get(PROFILE, JUDGE_LOGIN)).path("name").asString());
        assertProblem(422, send(PUT, PROFILE + "/SURNAME", PLAYER_LOGIN, "{\"value\":\"Два слова\"}", player));
        assertEquals(2.4, expect(200, send(PUT, PROFILE + "/SPORT_CATEGORY", PLAYER_LOGIN,
                "{\"value\":\"2,35\"}", player)).path("sportCategory").asDouble());
        assertProblem(403, get(IDENTITIES, PLAYER_LOGIN));
    }

    @Test
    public void linkedExternalAccountsAreOnlyVisibleToAdministrators() throws Exception {
        Csrf admin = csrf(ADMIN_LOGIN);
        String identity = """
                {"identity":{"provider":"TELEGRAM","externalId":"555111"},
                 "profile":{"name":"Иван","surname":"Соколов","username":"local_player"}}
                """;
        String id = expect(200, send(PUT, IDENTITIES + "/profile", ADMIN_LOGIN, identity, admin)).path("id").asString();
        String path = ADMIN_USERS + "/" + id + "/identities/TELEGRAM";
        assertProblem(403, get(path, JUDGE_LOGIN));
        JsonNode linked = expect(200, get(path, ADMIN_LOGIN));
        assertEquals("555111", linked.path("externalId").asString());
        assertEquals(linked, expect(200, get(IDENTITIES + "/by-username?username=local_player", ADMIN_LOGIN)));
        assertEquals(linked, expect(200, get(IDENTITIES + "?limit=1", ADMIN_LOGIN)).get(0).path("identity"));
        assertProblem(400, get(IDENTITIES + "?limit=0", ADMIN_LOGIN));
    }

    @Test
    public void photoRecognitionRequiresBoardAccessAndDoesNotSaveTheCandidate() throws Exception {
        Csrf judge = csrf(JUDGE_LOGIN);
        String id = createTournament(judge);
        String recognition = BOARD_ONE + HAND + RECOGNITION + TOURNAMENT_QUERY + id;
        String candidate = "AKQJT98765432...";
        when(photos.recognizeUpload(any(), any())).thenReturn(new HandPhotos.Recognition(Hand.fromPbn(candidate), Map.of()),
                new HandPhotos.RejectedRecognition(OptionalInt.of(10))).thenThrow(new HandPhotos.UnavailableException());
        byte[] image = {1, 2, 3};
        assertProblem(415, send(POST, recognition, JUDGE_LOGIN, "{}", judge));
        assertEquals(candidate, expect(200, upload(recognition, image, judge)).path("hand").asString());
        assertTrue(expect(200, get(BOARD_ONE + HAND + TOURNAMENT_QUERY + id, JUDGE_LOGIN)).path("hand").isNull());
        String board = expect(201, send(POST, BOARDS, JUDGE_LOGIN, "{\"number\":1}", judge)).path("id").asString();
        assertProblem(422, upload(BOARDS + "/" + board + HAND + RECOGNITION, image, judge));
        assertProblem(503, upload(recognition, image, judge));
        assertProblem(413, upload(recognition, new byte[HandPhotos.MAX_IMAGE_BYTES + 1], judge));
        verify(photos, times(3)).recognizeUpload(any(), any());
    }

    @Test
    public void minimaxJobReportsCallbackOnlyToTheRequester() throws Exception {
        Csrf player = csrf(PLAYER_LOGIN);
        String pbn = "[Board \"1\"]\n[Deal \"N:AKQJT98765432... .AKQJT98765432.. ..AKQJT98765432. ...AKQJT98765432\"]";
        String body = json.createObjectNode().put("number", 1).put("pbn", pbn).toString();
        String board = expect(201, send(POST, BOARDS, PLAYER_LOGIN, body, player)).path("id").asString();
        JsonNode job = expect(202, send(POST, BOARDS + "/" + board + MINIMAX, PLAYER_LOGIN, null, player));
        String status = BOARDS + MINIMAX + "/" + job.path(JOB_ID).asString();
        assertEquals("PENDING", expect(200, get(status, PLAYER_LOGIN)).path(STATE).asString());
        assertProblem(404, get(status, JUDGE_LOGIN));
        ArgumentCaptor<BoardAnalysisRequestDto> requests = ArgumentCaptor.forClass(BoardAnalysisRequestDto.class);
        verify(calculator).request(requests.capture());
        assertEquals(job.path(JOB_ID).asString(), requests.getValue().jobId().toString());
        analysis.reportFailure(requests.getValue(), "Таймаут");
        JsonNode outcome = expect(200, get(status, PLAYER_LOGIN));
        assertEquals("FAILED", outcome.path(STATE).asString());
        assertEquals("Таймаут", outcome.path("failure").asString());

        Csrf judge = csrf(JUDGE_LOGIN);
        String id = createTournament(judge);
        expect(204, send(POST, DIRECTOR + "/boards", JUDGE_LOGIN, "{\"boardId\":" + board + "}", judge));
        JsonNode retry = expect(202, send(POST, BOARD_ONE + MINIMAX + TOURNAMENT_QUERY + id, JUDGE_LOGIN, null, judge));
        verify(calculator, times(2)).request(requests.capture());
        TricksDto tricks = new TricksDto(6, 6, 7, 7, 7);
        analysis.save(requests.getValue(), new DoubleDummyDto(Map.of("N", tricks, "E", tricks, "S", tricks, "W", tricks)));
        String retryStatus = BOARDS + MINIMAX + "/" + retry.path(JOB_ID).asString();
        assertEquals("COMPLETED", expect(200, get(retryStatus, JUDGE_LOGIN)).path(STATE).asString());
        assertEquals(4, expect(200, get(BOARD_ONE + PROTOCOL, JUDGE_LOGIN)).path("board").path("doubleDummy").path("tricks").size());
    }

    @Test
    public void scopedPairRegistrationAndDetachingKeepThePairAndRestrictSearch() throws Exception {
        Csrf judge = csrf(JUDGE_LOGIN);
        Csrf player = csrf(PLAYER_LOGIN);
        String id = createTournament(judge);
        String pair = """
                {"tournamentId":"%s","first":{"playerId":"%s"},"second":{"profile":{"name":"Лев","surname":"LocalPartner"}}}
                """.formatted(id, PLAYER);
        expect(201, send(POST, REGISTER_PAIR, JUDGE_LOGIN, pair, judge));
        String search = "/api/users/by-surname?surname=LocalPartner";
        assertTrue(expect(200, get(search, PLAYER_LOGIN)).isEmpty());
        String scoped = search + "&tournamentId=" + id;
        assertEquals(id, expect(200, get(scoped, PLAYER_LOGIN)).get(0).path("scopeTournamentId").asString());
        assertProblem(403, get(scoped, ADMIN_LOGIN));
        String detach = PLAYER_PATH + "/binding" + TOURNAMENT_QUERY + id;
        assertTrue(expect(200, send(DELETE, detach, PLAYER_LOGIN, null, player)).path("changed").asBoolean());
        assertFalse(expect(200, send(DELETE, detach, PLAYER_LOGIN, null, player)).path("changed").asBoolean());
        assertProblem(403, get(scoped, PLAYER_LOGIN));
        String restore = TOURNAMENTS + "/" + id + "/player/binding";
        assertTrue(expect(200, send(PUT, restore, PLAYER_LOGIN, null, player)).path("changed").asBoolean());
        assertFalse(expect(200, send(PUT, restore, PLAYER_LOGIN, null, player)).path("changed").asBoolean());
        assertEquals(1, expect(200, get(DIRECTOR + "/start-options", JUDGE_LOGIN)).path("pairs").size());
        assertTrue(expect(200, send(DELETE, DIRECTOR + "/binding" + TOURNAMENT_QUERY + id, JUDGE_LOGIN, null, judge))
                .path("changed").asBoolean());
        assertProblem(404, get(SCHEDULE, JUDGE_LOGIN));
    }

    @Test
    public void personalTemplateCanBeAppliedByItsOwnerAndStartCanBeCancelled() throws Exception {
        Csrf judge = csrf(JUDGE_LOGIN);
        String id = tournamentWithPairs(judge);
        String template = """
                {"type":"howell","roundsCount":1,"pairsCount":2,"description":"Личный",
                 "body":[{"ns":1,"ew":2,"boardSetNumber":1,"roundNumber":1,"tableNumber":0}]}
                """;
        expect(201, send(POST, MY_MOVEMENTS, JUDGE_LOGIN, template, judge));
        String templateId = expect(200, get(MY_MOVEMENTS, JUDGE_LOGIN)).get(0).path("id").asString();
        String path = MY_MOVEMENTS + "/" + templateId;
        assertEquals(JUDGE, expect(200, get(path, JUDGE_LOGIN)).path("authorId").asString());
        assertProblem(404, get(path, PLAYER_LOGIN));
        String catalog = CATALOG + id + "&boardCount=2";
        assertTrue(expect(200, get(catalog, JUDGE_LOGIN)).toString().contains(templateId));
        ObjectNode input = json.createObjectNode().put(TOURNAMENT_ID, id).put("templateId", templateId).put("boardCount", 2);
        JsonNode preview = plan(TEMPLATE, input, judge);
        assertEquals(2, preview.path("edit").path("additions").size());
        assertTrue(scheduledBoards().isEmpty());
        apply(TEMPLATE, input, preview, judge);
        assertEquals(2, scheduledBoards().size());
        String tournament = TOURNAMENTS + "/" + id;
        assertTrue(expect(200, get(tournament + "/readiness?transition=start", JUDGE_LOGIN)).path("blockers").isEmpty());
        assertProblem(403, get(tournament + "/readiness?transition=start", PLAYER_LOGIN));
        assertProblem(400, get(tournament + "/readiness?transition=other", JUDGE_LOGIN));
        assertProblem(409, send(POST, START + TOURNAMENT_QUERY + UUID.randomUUID(), JUDGE_LOGIN, null, judge));
        expect(204, send(POST, START + TOURNAMENT_QUERY + id, JUDGE_LOGIN, null, judge));
        expect(204, send(POST, DIRECTOR + "/cancel-start", JUDGE_LOGIN, null, judge));
        assertTrue(scheduledBoards().isEmpty());
    }

    @Test
    public void scheduleIsRecomputedForConfirmationAndProtectsAgainstStalePlansAndChangedRemovals() throws Exception {
        Csrf judge = csrf(JUDGE_LOGIN);
        String id = tournamentWithPairs(judge);
        ObjectNode first = meeting(id, 1);
        JsonNode preview = plan(MEETINGS, first, judge);
        JsonNode tampered = preview.deepCopy();
        ((ObjectNode) tampered.path("edit").path("additions").get(0)).put("board", 99);
        assertProblem(409, send(POST, MEETINGS, JUDGE_LOGIN, confirmed(first, tampered), judge));
        assertTrue(scheduledBoards().isEmpty());
        apply(MEETINGS, first, preview, judge);
        String lookup = CURRENT + "/meetings" + TOURNAMENT_QUERY + id + "&nsPairId=" + first.path(NS_PAIR_ID).asString()
                + "&ewPairId=" + first.path(EW_PAIR_ID).asString();
        assertEquals(1, expect(200, get(lookup, PLAYER_LOGIN)).get(0).path("table").asInt());
        String member = DIRECTOR + "/players/" + PLAYER;
        JsonNode removal = expect(200, get(member + "/removal", JUDGE_LOGIN));
        assertEquals(1, removal.path("unplayed").size());
        assertProblem(409, send(DELETE, member, JUDGE_LOGIN, null, judge));
        ObjectNode clear = json.createObjectNode().put(TOURNAMENT_ID, id);
        JsonNode previousClear = plan(CLEAR, clear, judge);
        ObjectNode second = meeting(id, 2);
        apply(MEETINGS, second, plan(MEETINGS, second, judge), judge);
        assertProblem(409, send(POST, CLEAR, JUDGE_LOGIN, confirmed(clear, previousClear), judge));
        JsonNode changed = expect(409, send(DELETE, member, JUDGE_LOGIN, removal.toString(), judge)).path(CONFIRMATION);
        assertEquals(2, changed.path("unplayed").size());
        assertEquals(2, scheduledBoards().size());
        String deleteMeeting = MEETINGS + "/removal";
        ObjectNode target = second.deepCopy();
        target.remove("tableNumber");
        apply(deleteMeeting, target, plan(deleteMeeting, target, judge), judge);
        assertEquals(1, scheduledBoards().size());
        assertProblem(409, send(DELETE, member, JUDGE_LOGIN, changed.toString(), judge));
        changed = expect(200, get(member + "/removal", JUDGE_LOGIN));
        assertEquals(2, expect(200, send(DELETE, member, JUDGE_LOGIN, changed.toString(), judge)).size());
        assertTrue(scheduledBoards().isEmpty());
    }

    @Test
    public void directorMustAcknowledgeAnUnplayedBoardAndPlayerCannotUseTheAcknowledgement() throws Exception {
        Csrf judge = csrf(JUDGE_LOGIN);
        String tournamentId = createTournament(judge);
        String hand = BOARD_ONE + HAND + TOURNAMENT_QUERY + tournamentId;
        expect(200, send(PUT, hand, JUDGE_LOGIN, NORTH_HAND, judge));
        String byNumber = BOARD_ONE + PROTOCOL;
        JsonNode board = expect(200, get(byNumber, JUDGE_LOGIN)).path("board");
        String byId = BOARDS + "/" + board.path("id").asInt() + PROTOCOL;
        addPair(judge, JUDGE, PLAYER);
        assertProblem(403, get(byNumber, PLAYER_LOGIN));
        JsonNode conflict = expect(409, get(byNumber, JUDGE_LOGIN));
        assertEquals("unplayed-board", conflict.path("code").asString());
        assertFalse(conflict.has("board"));
        JsonNode warning = conflict.path(CONFIRMATION);
        assertEquals(tournamentId, warning.path(TOURNAMENT_ID).asString());
        assertEquals(warning, expect(409, get(byId, JUDGE_LOGIN)).path(CONFIRMATION));
        assertEquals(board, expect(200, send(POST, byId, JUDGE_LOGIN, warning.toString(), judge)).path("board"));
        assertEquals(board, expect(200, send(POST, byNumber, JUDGE_LOGIN, warning.toString(), judge)).path("board"));
        assertProblem(409, send(POST, byNumber, PLAYER_LOGIN, warning.toString(), csrf(PLAYER_LOGIN)));
        assertProblem(400, send(POST, byNumber, JUDGE_LOGIN, "{}", judge));
        createTournament(judge);
        assertProblem(409, send(POST, byNumber, JUDGE_LOGIN, warning.toString(), judge));
    }

    @Test
    public void sharedDealAndBulkClearRecheckTheLinkedTournamentsBeforeDeleting() throws Exception {
        Csrf judge = csrf(JUDGE_LOGIN);
        String first = createTournament(judge);
        expect(200, send(PUT, BOARD_ONE + HAND + TOURNAMENT_QUERY + first, JUDGE_LOGIN, NORTH_HAND, judge));
        JsonNode initial = expect(200, get(BOARD_ONE + DEAL + CLEAR_PREVIEW, JUDGE_LOGIN));
        int boardId = initial.path("boardId").asInt();
        String byId = BOARDS + "/" + boardId + DEAL;
        JsonNode single = expect(200, get(byId + CLEAR_PREVIEW, JUDGE_LOGIN));
        String second = createTournament(judge);
        JsonNode oldPlan = expect(200, get(DEALS + CLEAR_PREVIEW, JUDGE_LOGIN));
        expect(204, send(POST, DIRECTOR + "/boards", JUDGE_LOGIN, "{\"boardId\":%d}".formatted(boardId), judge));
        assertProblem(409, send(DELETE, DEALS, JUDGE_LOGIN, oldPlan.toString(), judge));
        assertProblem(409, send(DELETE, byId, JUDGE_LOGIN, single.toString(), judge));
        assertProblem(409, send(DELETE, BOARD_ONE + DEAL, JUDGE_LOGIN, initial.toString(), judge));
        JsonNode warning = expect(409, send(DELETE, BOARD_ONE + DEAL, JUDGE_LOGIN, null, judge)).path(CONFIRMATION);
        assertEquals(2, warning.path("linkedTournamentIds").size());
        String hand = BOARD_ONE + HAND + TOURNAMENT_QUERY + second;
        assertFalse(expect(200, get(hand, JUDGE_LOGIN)).path("hand").isNull());
        expect(204, send(DELETE, BOARD_ONE + DEAL, JUDGE_LOGIN, warning.toString(), judge));
        assertTrue(expect(200, get(hand, JUDGE_LOGIN)).path("hand").isNull());
        expect(200, send(PUT, hand, JUDGE_LOGIN, NORTH_HAND, judge));
        JsonNode plan = expect(409, send(DELETE, DEALS, JUDGE_LOGIN, null, judge)).path(CONFIRMATION);
        assertEquals(1, plan.path("sharedDeals").size());
        assertEquals(1, expect(200, send(DELETE, DEALS, JUDGE_LOGIN, plan.toString(), judge)).path("count").asInt());
        assertTrue(expect(200, get(hand, JUDGE_LOGIN)).path("hand").isNull());
    }

    @Test
    public void swappingPairsRequiresAnUpToDatePreview() throws Exception {
        Csrf judge = csrf(JUDGE_LOGIN);
        String id = tournamentWithPairs(judge);
        ObjectNode first = meeting(id, 1);
        apply(MEETINGS, first, plan(MEETINGS, first, judge), judge);
        ObjectNode swap = json.createObjectNode().put(TOURNAMENT_ID, id)
                .put("firstPairId", first.path(NS_PAIR_ID).asString()).put("secondPairId", first.path(EW_PAIR_ID).asString());
        String path = SCHEDULE + "/swap-pairs";
        JsonNode preview = plan(path, swap, judge);
        assertEquals(first.path(EW_PAIR_ID), preview.path("after").get(0).path("ns"));
        assertEquals(first.path(NS_PAIR_ID), scheduledBoards().get(0).path("placement").path("ns"));
        apply(path, swap, preview, judge);
        assertEquals(first.path(EW_PAIR_ID), scheduledBoards().get(0).path("placement").path("ns"));
        assertProblem(409, send(POST, path, JUDGE_LOGIN, confirmed(swap, preview), judge));
    }

    @Test
    public void freeEntryAlongsideScheduleAndSwappingAxesPreserveApprovedResults() throws Exception {
        Csrf judge = csrf(JUDGE_LOGIN);
        Csrf player = csrf(PLAYER_LOGIN);
        String id = tournamentWithPairs(judge);
        ObjectNode first = meeting(id, 1);
        apply(MEETINGS, first, plan(MEETINGS, first, judge), judge);
        expect(204, send(POST, START, JUDGE_LOGIN, null, judge));
        String context = PLAYER_PATH + "/entry-context";
        assertTrue(expect(200, get(context, PLAYER_LOGIN)).path(WITH_MOVEMENT).asBoolean());
        assertFalse(expect(200, get(context + OUTSIDE, PLAYER_LOGIN)).path(WITH_MOVEMENT).asBoolean());
        String second = PLAYER_PATH + "/boards/2";
        assertEquals(1, expect(200, get(second + "/opponents" + OUTSIDE, PLAYER_LOGIN)).size());
        JsonNode entry = expect(201, send(POST, second + "/entries" + OUTSIDE, PLAYER_LOGIN,
                FREE_ENTRY.formatted(OTHER_FIRST), player));
        String byTournament = TOURNAMENTS + "/" + id;
        assertEquals(2, expect(200, get(byTournament + "/boards", JUDGE_LOGIN)).size());
        assertProblem(403, get(byTournament + "/confirmations?scope=tournament", PLAYER_LOGIN));
        assertProblem(400, get(byTournament + "/confirmations?scope=all", PLAYER_LOGIN));
        assertTrue(expect(200, get(byTournament + "/confirmations?scope=mine_submitted", PLAYER_LOGIN)).isEmpty());
        JsonNode options = expect(200, get(ENTRY_OPTIONS, JUDGE_LOGIN));
        assertTrue(options.path(WITH_MOVEMENT).asBoolean());
        assertFalse(options.path("correctionOnly").asBoolean());
        ObjectNode swap = json.createObjectNode().put(TOURNAMENT_ID, id).put("boardNumber", 2)
                .put("firstPairId", first.path(NS_PAIR_ID).asString()).put("secondPairId", first.path(EW_PAIR_ID).asString());
        String axes = SCHEDULE + "/swap-axes";
        JsonNode change = plan(axes, swap, judge);
        assertEquals(entry.path("entryId"), change.path("recorded").path("entryId"));
        apply(axes, swap, change, judge);
        assertProblem(409, send(POST, axes, JUDGE_LOGIN, confirmed(swap, change), judge));
        ObjectNode clear = json.createObjectNode().put(TOURNAMENT_ID, id);
        apply(CLEAR, clear, plan(CLEAR, clear, judge), judge);
        JsonNode remaining = scheduledBoards();
        assertEquals(1, remaining.size());
        assertEquals(entry.path("entryId"), remaining.get(0).path("entryId"));
        assertEquals(entry.path("entry").path("ew").path("id"), remaining.get(0).path("placement").path("ns"));
        expect(204, send(POST, DIRECTOR + "/publish-results", JUDGE_LOGIN, null, judge));
        expect(204, send(POST, DIRECTOR + "/finish", JUDGE_LOGIN, null, judge));
        assertTrue(expect(200, get(ENTRY_OPTIONS, JUDGE_LOGIN)).path("correctionOnly").asBoolean());
        assertEquals(1, expect(200, get(byTournament + "/director/boards/2/meetings", JUDGE_LOGIN)).size());
    }

    private String createTournament(Csrf judge) throws Exception {
        expect(201, send(POST, TOURNAMENTS, JUDGE_LOGIN, "{\"name\":\"Турнир API\",\"countType\":\"IMP\"}", judge));
        return expect(200, get(CURRENT, JUDGE_LOGIN)).path("directorTournament").path("tournament").path("id").asString();
    }

    private String tournamentWithPairs(Csrf judge) throws Exception {
        String id = createTournament(judge);
        addPair(judge, PLAYER, PARTNER);
        addPair(judge, OTHER_FIRST, OTHER_SECOND);
        return id;
    }

    private ObjectNode meeting(String id, int board) throws Exception {
        JsonNode pairs = expect(200, get(CURRENT + "/meetings/pairs", PLAYER_LOGIN)).path("pairs");
        return json.createObjectNode().put(TOURNAMENT_ID, id).put("boardNumber", board).put("tableNumber", 1)
                .put(NS_PAIR_ID, pairs.get(0).path("id").asString()).put(EW_PAIR_ID, pairs.get(1).path("id").asString());
    }

    private JsonNode scheduledBoards() throws Exception {
        return expect(200, get(SCHEDULE, JUDGE_LOGIN)).path("boards");
    }

    private JsonNode plan(String path, ObjectNode input, Csrf judge) throws Exception {
        return expect(200, send(POST, path, JUDGE_LOGIN, input.toString(), judge));
    }

    private String confirmed(ObjectNode input, JsonNode preview) {
        ObjectNode request = input.deepCopy();
        request.set(CONFIRMATION, preview);
        return request.toString();
    }

    private void apply(String path, ObjectNode input, JsonNode preview, Csrf judge) throws Exception {
        expect(204, send(POST, path, JUDGE_LOGIN, confirmed(input, preview), judge));
    }

    private void addPair(Csrf judge, String first, String second) throws Exception {
        expect(204, send(POST, DIRECTOR + "/pairs", JUDGE_LOGIN,
                "{\"firstPlayerId\":\"%s\",\"secondPlayerId\":\"%s\"}".formatted(first, second), judge));
    }

    private Csrf csrf(String username) throws Exception {
        HttpResponse<String> response = get(ME + "/csrf", username);
        JsonNode payload = expect(200, response);
        String cookie = response.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
        return new Csrf(cookie, payload.path("headerName").asString(), payload.path("token").asString());
    }

    private HttpResponse<String> get(String path, String username) throws Exception {
        return send("GET", path, username, null, null);
    }

    private HttpResponse<String> send(String method, String path, String username, String payload, Csrf csrf) throws Exception {
        HttpRequest.Builder request = request(path, username, csrf);
        if (payload == null) {
            request.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            request.header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(payload));
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> upload(String path, byte[] image, Csrf csrf) throws Exception {
        HttpRequest request = request(path, JUDGE_LOGIN, csrf).header("Content-Type", "image/jpeg")
                .POST(HttpRequest.BodyPublishers.ofByteArray(image)).build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest.Builder request(String path, String username, Csrf csrf) {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
        if (username != null) {
            String credentials = Base64.getEncoder().encodeToString((username + ":" + PASSWORD).getBytes(StandardCharsets.UTF_8));
            request.header("Authorization", "Basic " + credentials);
        }
        if (csrf != null) {
            request.header("Cookie", csrf.cookie()).header(csrf.headerName(), csrf.token());
        }
        return request;
    }

    private JsonNode expect(int status, HttpResponse<String> response) {
        assertEquals(status, response.statusCode(), response.body());
        return response.body().isEmpty() ? json.nullNode() : json.readTree(response.body());
    }

    private void assertProblem(int status, HttpResponse<String> response) {
        assertTrue(response.headers().firstValue("Content-Type").orElse("").startsWith("application/problem+json"), response.body());
        assertEquals(status, expect(status, response).path("status").asInt());
    }

    private record Csrf(String cookie, String headerName, String token) {}
}
