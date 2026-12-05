package thor.bridge_tournament.localapi;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import thor.bridge_tournament.BridgeTournamentApplication;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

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
    private static final String ME = "/api/me";
    private static final String JUDGE_LOGIN = "judge";
    private static final String PLAYER_LOGIN = "player";
    private static final String ADMIN_LOGIN = "admin";
    private final HttpClient http = HttpClient.newHttpClient();
    @Autowired private JdbcTemplate database;
    @Autowired private ObjectMapper json;
    @Autowired private ApplicationContext application;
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
        assertEquals(PLAYER, expect(200, get(ME, PLAYER_LOGIN)).path("userId").asText());
        assertFalse(application.containsBean("telegramClient"));
        assertFalse(application.containsBean("telegramBotMainClass"));

        assertProblem(403, get(ADMIN_USERS, PLAYER_LOGIN));
        assertProblem(403, send("POST", BOARDS, PLAYER_LOGIN, "{\"number\": 1}", null));
        Csrf admin = csrf(ADMIN_LOGIN);
        String profile = "{\"name\":\"Новый\",\"surname\":\"Игрок\"}";
        assertFalse(expect(201, send("POST", ADMIN_USERS, ADMIN_LOGIN, profile, admin)).path("id").asText().isBlank());
        assertProblem(400, send("POST", BOARDS, ADMIN_LOGIN, "{\"number\": 0}", admin));
        assertProblem(404, get(BOARDS + "/2147483647/protocol", PLAYER_LOGIN));
        assertProblem(404, get(TOURNAMENTS + "/" + UUID.randomUUID() + "/registration-players", PLAYER_LOGIN));
    }

    @Test
    public void currentTournamentPreservesRolesAndConfirmationSnapshot() throws Exception {
        Csrf judge = csrf(JUDGE_LOGIN);
        Csrf player = csrf(PLAYER_LOGIN);
        String tournamentInput = "{\"name\":\"Командник API\",\"countType\":\"IMP\",\"withMovement\":false}";
        expect(201, send("POST", TOURNAMENTS, JUDGE_LOGIN, tournamentInput, judge));
        JsonNode tournament = expect(200, get(CURRENT, JUDGE_LOGIN)).path("directorTournament").path("tournament");
        assertEquals(JUDGE, tournament.path("ownerId").asText());
        String tournamentId = tournament.path("id").asText();
        addPair(judge, PLAYER, PARTNER);
        addPair(judge, OTHER_FIRST, OTHER_SECOND);
        assertProblem(403, get(CURRENT + "/results", PLAYER_LOGIN));
        assertProblem(409, get(PLAYER_TEAM + "/registration-options", PLAYER_LOGIN));
        JsonNode earlyFinish = expect(409, send("POST", DIRECTOR + "/finish", JUDGE_LOGIN, null, judge));
        assertEquals("Сначала запустите турнир, затем опубликуйте предварительные результаты.",
                earlyFinish.path("detail").asText());
        expect(204, send("PUT", DIRECTOR + "/settings/TEAMS_ENABLED", JUDGE_LOGIN, "{\"value\":\"true\"}", judge));

        JsonNode options = expect(200, get(PLAYER_TEAM + "/registration-options", PLAYER_LOGIN));
        String first = options.path("ownPairId").asText();
        String second = options.path("pairs").get(0).path("id").asText();
        String team = """
                {"tournamentId":"%s","firstPairId":"%s","secondPairId":"%s","name":"Первая"}
                """.formatted(tournamentId, first, second);
        expect(204, send("POST", PLAYER_TEAM, PLAYER_LOGIN, team, player));
        HttpResponse<String> conflict = send("POST", DIRECTOR_TEAMS, JUDGE_LOGIN, team, judge);
        assertProblem(409, conflict);
        String previousTeamId = json.readTree(conflict.body()).path("teams").get(0).path("id").asText();
        String confirmed = """
                {"tournamentId":"%s","firstPairId":"%s","secondPairId":"%s","name":"Новая","confirmedTeamIds":["%s"]}
                """.formatted(tournamentId, first, second, previousTeamId);
        expect(204, send("POST", DIRECTOR_TEAMS, JUDGE_LOGIN, confirmed, judge));
        JsonNode report = expect(200, get(CURRENT + "/team-results?scoring=MP", JUDGE_LOGIN));
        assertEquals("MP", report.path("tournament").path("countType").asText());
        assertEquals("Новая", report.path("teams").get(0).path("name").asText());
    }

    @Test
    public void boardProtocolsEncodeScoredEntriesAsJsonObjects() throws Exception {
        Csrf player = csrf(PLAYER_LOGIN);
        String boardId = expect(201, send("POST", BOARDS, PLAYER_LOGIN, "{\"number\": 1}", player)).path("id").asText();
        JsonNode result = expect(201, send("POST", BOARDS + "/" + boardId + "/entries/mp", PLAYER_LOGIN,
                "{\"contract\": \"pass\", \"result\": 0}", player));
        String entryId = result.path("entryId").asText();
        JsonNode protocol = expect(200, get(BOARDS + "/" + boardId + "/protocol", PLAYER_LOGIN));
        assertEquals(entryId, protocol.path("entries").get(0).path("entry").path("id").asText());
        assertEquals(50, protocol.path("entries").get(0).path("points").asInt());
        int staleRevision = result.path("entry").path("revision").asInt() + 1;
        assertProblem(409, send("PUT", "/api/entries/last/" + entryId, PLAYER_LOGIN,
                "{\"revision\":%d,\"entry\":{\"contract\":\"pass\",\"result\":0}}".formatted(staleRevision), player));
    }

    private void addPair(Csrf judge, String first, String second) throws Exception {
        expect(204, send("POST", DIRECTOR + "/pairs", JUDGE_LOGIN,
                "{\"firstPlayerId\":\"%s\",\"secondPlayerId\":\"%s\"}".formatted(first, second), judge));
    }

    private Csrf csrf(String username) throws Exception {
        HttpResponse<String> response = get(ME + "/csrf", username);
        JsonNode payload = expect(200, response);
        String cookie = response.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
        return new Csrf(cookie, payload.path("headerName").asText(), payload.path("token").asText());
    }

    private HttpResponse<String> get(String path, String username) throws Exception {
        return send("GET", path, username, null, null);
    }

    private HttpResponse<String> send(String method, String path, String username, String payload, Csrf csrf) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
        if (username != null) {
            String credentials = Base64.getEncoder().encodeToString((username + ":" + PASSWORD).getBytes(StandardCharsets.UTF_8));
            request.header("Authorization", "Basic " + credentials);
        }
        if (csrf != null) {
            request.header("Cookie", csrf.cookie()).header(csrf.headerName(), csrf.token());
        }
        if (payload == null) {
            request.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            request.header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(payload));
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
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
