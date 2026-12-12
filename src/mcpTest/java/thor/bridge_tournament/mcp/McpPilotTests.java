package thor.bridge_tournament.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.telegram.telegrambots.meta.api.methods.groupadministration.GetChat;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.api.objects.chat.Chat;
import org.telegram.telegrambots.meta.api.objects.chat.ChatFullInfo;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.BridgeTournamentApplication;
import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.core.service.TelegramAccountChangeService;
import thor.bridge_tournament.mcp.auth.McpAuthorizations;
import thor.bridge_tournament.mcp.auth.McpLoginRequests;
import thor.bridge_tournament.mcp.auth.McpSecurity;
import thor.bridge_tournament.mcp.auth.McpTelegramConsentHandler;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ActiveProfiles({"test", McpApplication.PROFILE})
@SpringBootTest(classes = BridgeTournamentApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"telegrambots.enabled=false", "bot.token=test-token", "bot.username=BridgeTestBot",
                "spring.datasource.url=jdbc:tc:postgresql:15-alpine:///mcp_pilot"})
public class McpPilotTests {
    private static final String ISSUER = "http://127.0.0.1:8082";
    private static final String RESOURCE = ISSUER + McpRoutes.MCP;
    private static final String LIST_TOOLS = """
            {"jsonrpc":"2.0","id":1,"method":"tools/list"}
            """;
    private final ObjectMapper json = new ObjectMapper();
    private final HttpClient http = HttpClient.newHttpClient();

    @LocalServerPort private int port;
    @Autowired private UserIdentityService identities;
    @Autowired private TournamentService tournaments;
    @Autowired private McpTelegramConsentHandler telegramConsent;
    @Autowired private TelegramAccountChangeService contacts;
    @Autowired private JdbcClient jdbc;
    @MockitoBean private TelegramClient telegram;

    @Test
    public void grantsReadToTheHttpClientThatStartedTheApprovedRequest() throws Exception {
        HttpResponse<String> unauthenticated = rpc(null, LIST_TOOLS, null);
        assertEquals(401, unauthenticated.statusCode());
        String challenge = unauthenticated.headers().firstValue("WWW-Authenticate").orElseThrow();
        assertTrue(challenge.startsWith("Bearer resource_metadata=\"" + ISSUER + McpRoutes.RESOURCE_METADATA_ROOT + "\""), challenge);
        assertTrue(challenge.contains("scope=\"" + McpSecurity.READ_SCOPE + "\""), challenge);
        assertEquals(1, challenge.split("resource_metadata=", -1).length - 1, challenge);
        JsonNode metadata = json.readTree(get(McpRoutes.RESOURCE_METADATA_ROOT).body());
        assertEquals(RESOURCE, metadata.path("resource").asText());
        assertEquals(ISSUER + McpRoutes.AUTH_START, metadata.path("telegram_auth").path("start_endpoint").asText());
        assertEquals(ISSUER + McpRoutes.AUTH_TOKEN, metadata.path("telegram_auth").path("token_endpoint").asText());
        assertEquals(RESOURCE, json.readTree(get(McpRoutes.RESOURCE_METADATA).body()).path("resource").asText());

        long telegramId = 123456L;
        String username = "pilot_read";
        UUID actor = register(telegramId, username);
        tournaments.createTournament(actor, "MP", "Тестовый турнир");
        UUID tournament = tournaments.getCurrentTournaments(actor).directorTournament().tournament().id();

        HttpResponse<String> started = post(McpRoutes.AUTH_START, Map.of("username", "@PILOT_READ"));
        assertEquals(202, started.statusCode(), started.body());
        assertTrue(started.headers().firstValue("Cache-Control").orElseThrow().contains("no-store"));
        assertTrue(started.headers().firstValue("Set-Cookie").isEmpty());
        JsonNode grant = json.readTree(started.body());
        assertEquals(McpLoginRequests.POLL_INTERVAL_SECONDS, grant.path("interval").asInt());
        String deviceCode = grant.path("device_code").asText();

        SendMessage message = sentConsent();
        assertTrue(message.getText().contains(grant.path("user_code").asText()));
        assertFalse(message.getText().contains(deviceCode));
        String approve = decision(message, 0);
        decideInTelegram(approve, telegramId + 1);
        assertEquals("authorization_pending", json.readTree(exchange(deviceCode).body()).path("error").asText());
        decideInTelegram(approve, telegramId);
        assertEquals(410, exchange(approve.substring(approve.lastIndexOf(':') + 1)).statusCode());

        HttpResponse<String> issued = exchange(deviceCode);
        assertEquals(200, issued.statusCode(), issued.body());
        JsonNode issuedToken = json.readTree(issued.body());
        String token = issuedToken.path("access_token").asText();
        assertEquals(McpSecurity.READ_SCOPE, issuedToken.path("scope").asText());
        assertEquals("Bearer", issuedToken.path("token_type").asText());
        assertFalse(issuedToken.has("expires_in"));
        assertEquals(actor.toString(), new McpAuthorizations(jdbc, RESOURCE).find(token).orElseThrow().subject());
        assertEquals(410, exchange(deviceCode).statusCode());

        assertEquals(200, rpc(token, LIST_TOOLS, null).statusCode());
        assertEquals(403, rpc(token, LIST_TOOLS, "https://another.example").statusCode());
        JsonNode current = tool(token, "get_my_context", Map.of());
        assertEquals(actor.toString(), current.path("profile").path("id").asText());
        assertEquals(tournament.toString(), current.path("director").path("id").asText());
        assertEquals("WRITE_SCOPE_REQUIRED", tool(token, "create_tournament", Map.of("name", "Другой", "scoring", "MP")).path("code").asText());
    }

    @Test
    public void writeRequiresExplicitConsentAndTheRecipientCanDeny() throws Exception {
        long telegramId = 123457L;
        register(telegramId, "pilot_write");
        assertEquals(400, post(McpRoutes.AUTH_START, Map.of("username", "pilot_write", "scope", McpSecurity.WRITE_SCOPE)).statusCode());
        HttpResponse<String> started = post(McpRoutes.AUTH_START, Map.of("username", "pilot_write", "scope", McpSecurity.READ_WRITE_SCOPE));
        assertEquals(202, started.statusCode(), started.body());
        assertEquals(429, post(McpRoutes.AUTH_START, Map.of("username", "@PILOT_WRITE")).statusCode());

        SendMessage message = sentConsent();
        assertTrue(message.getText().contains("просмотр и изменение"));
        decideInTelegram(decision(message, 1), telegramId);
        String deviceCode = json.readTree(started.body()).path("device_code").asText();
        HttpResponse<String> denied = exchange(deviceCode);
        assertEquals(403, denied.statusCode(), denied.body());
        assertEquals("access_denied", json.readTree(denied.body()).path("error").asText());
    }

    @Test
    public void confirmedWriteRequestCanStillRegisterItsOwnTelegramProfile() throws Exception {
        long telegramId = 123458L;
        String username = "pilot_new";
        contacts.rememberContact(telegramId, username);
        mockTelegramChat(username);
        HttpResponse<String> started = post(McpRoutes.AUTH_START, Map.of("username", username, "scope", McpSecurity.READ_WRITE_SCOPE));
        assertEquals(202, started.statusCode(), started.body());
        decideInTelegram(decision(sentConsent(), 0), telegramId);
        HttpResponse<String> issued = exchange(json.readTree(started.body()).path("device_code").asText());
        assertEquals(200, issued.statusCode(), issued.body());
        JsonNode token = json.readTree(issued.body());
        assertEquals(McpSecurity.READ_WRITE_SCOPE, token.path("scope").asText());
        String access = token.path("access_token").asText();
        JsonNode profile = tool(access, "save_my_profile", Map.of("first_name", "Иван", "surname", "Пилотов"));
        assertTrue(profile.hasNonNull("user_id"), profile::toString);
        assertEquals(profile.path("user_id"), tool(access, "get_my_context", Map.of()).path("profile").path("id"));
        assertEquals("CREATED", tool(access, "create_tournament", Map.of("name", "Турнир агента", "scoring", "MP"))
                .path("status").asText());
    }

    @Test
    public void unknownUsernameDoesNotSendARequestAndOldBrowserEndpointsAreClosed() throws Exception {
        HttpResponse<String> started = post(McpRoutes.AUTH_START, Map.of("username", "pilot_unknown"));
        assertEquals(202, started.statusCode(), started.body());
        JsonNode grant = json.readTree(started.body());
        assertEquals("authorization_pending", json.readTree(exchange(grant.path("device_code").asText()).body()).path("error").asText());
        verify(telegram, never()).execute(any(SendMessage.class));
        assertEquals(403, get("/oauth2/authorize").statusCode());
        assertEquals(403, get("/mcp/login").statusCode());
        assertEquals(403, post("/oauth2/token", Map.of()).statusCode());
    }

    @Test
    public void previouslyIssuedBearerTokensStillWorkUntilRevoked() throws Exception {
        UUID actor = register(123459L, "pilot_legacy");
        String bearer = UUID.randomUUID().toString();
        String authorizationId = UUID.randomUUID().toString();
        jdbc.sql("""
                INSERT INTO mcp_access_tokens
                    (authorization_id, token_hash, client_id, principal_name, resource, scopes, issued_at, revoked)
                VALUES (?, sha256(convert_to(?, 'UTF8')), 'bridge-mcp-pilot', ?, ?, 'bridge:read', now(), false)
                """).params(authorizationId, bearer, actor.toString(), RESOURCE).update();
        assertEquals(200, rpc(bearer, LIST_TOOLS, null).statusCode());

        jdbc.sql("UPDATE mcp_access_tokens SET revoked = true WHERE authorization_id = ?").param(authorizationId).update();
        assertEquals(401, rpc(bearer, LIST_TOOLS, null).statusCode());
    }

    private UUID register(long telegramId, String username) throws Exception {
        mockTelegramChat(username);
        ExternalIdentity identity = new ExternalIdentity(IdentityProvider.TELEGRAM, Long.toString(telegramId));
        return identities.register(identity, new UserDto(null, username, "Иван", "Пилотов", null));
    }

    private void mockTelegramChat(String username) throws Exception {
        ChatFullInfo chat = mock(ChatFullInfo.class);
        when(chat.getType()).thenReturn("private");
        when(chat.getUserName()).thenReturn(username);
        when(telegram.execute(any(GetChat.class))).thenReturn(chat);
    }

    private SendMessage sentConsent() throws Exception {
        ArgumentCaptor<SendMessage> sent = ArgumentCaptor.forClass(SendMessage.class);
        verify(telegram).execute(sent.capture());
        return sent.getValue();
    }

    private static String decision(SendMessage message, int button) {
        return ((InlineKeyboardMarkup) message.getReplyMarkup()).getKeyboard().getFirst().get(button).getCallbackData();
    }

    private void decideInTelegram(String data, long telegramId) throws Exception {
        Message message = new Message();
        message.setChat(new Chat(telegramId, "private"));
        CallbackQuery callback = new CallbackQuery();
        callback.setId("approval");
        callback.setFrom(new User(telegramId, "Иван", false));
        callback.setMessage(message);
        callback.setData(data);
        Update update = new Update();
        update.setCallbackQuery(callback);
        assertTrue(telegramConsent.canHandle(update));
        telegramConsent.handle(update, telegram);
    }

    private JsonNode tool(String token, String name, Map<String, Object> arguments) throws Exception {
        String body = json.writeValueAsString(Map.of("jsonrpc", "2.0", "id", 1, "method", "tools/call",
                "params", Map.of("name", name, "arguments", arguments)));
        HttpResponse<String> result = rpc(token, body, null);
        assertEquals(200, result.statusCode(), result.body());
        return json.readTree(result.body()).path("result").path("structuredContent");
    }

    private HttpResponse<String> exchange(String code) throws Exception {
        return post(McpRoutes.AUTH_TOKEN, Map.of("device_code", code));
    }

    private HttpResponse<String> rpc(String token, String body, String origin) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(url(McpRoutes.MCP))
                .header("Content-Type", "application/json").header("Accept", "application/json, text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (token != null) request.header("Authorization", "Bearer " + token);
        if (origin != null) request.header("Origin", origin);
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> post(String path, Map<String, String> body) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(url(path)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(String path) throws Exception {
        return http.send(HttpRequest.newBuilder(url(path)).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private URI url(String path) {
        return URI.create("http://127.0.0.1:" + port + path);
    }
}
