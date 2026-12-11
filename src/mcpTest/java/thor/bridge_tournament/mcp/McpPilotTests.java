package thor.bridge_tournament.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.security.oauth2.server.resource.introspection.BadOpaqueTokenException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.telegram.telegrambots.meta.api.methods.groupadministration.GetChat;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.api.objects.chat.ChatFullInfo;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.exception.TournamentAccessException;
import thor.bridge_tournament.core.port.dto.UserTournamentContextDto;
import thor.bridge_tournament.core.port.dto.tournament.CurrentTournamentsDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentPlayers;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentResultsDto;
import thor.bridge_tournament.core.port.input.TournamentResultService;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.mcp.auth.McpAuthorizations;
import thor.bridge_tournament.mcp.auth.McpLoginController;
import thor.bridge_tournament.mcp.auth.McpLoginRequests;
import thor.bridge_tournament.mcp.auth.McpSecurity;
import thor.bridge_tournament.mcp.auth.McpTelegramConsentHandler;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ActiveProfiles({"test", McpApplication.PROFILE})
@SpringBootTest(classes = McpPilotTests.TestApp.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "telegrambots.enabled=false",
                "spring.datasource.url=jdbc:tc:postgresql:15-alpine:///mcp_pilot",
                "server.address=127.0.0.1",
                "bridge.mcp.issuer=http://127.0.0.1:8082",
                "bridge.mcp.client-id=bridge-test",
                "bridge.mcp.client-name=Test Client",
                "bridge.mcp.redirect-uris=http://127.0.0.1:8090/callback",
                "bot.username=BridgeTestBot"
        })
public class McpPilotTests {
    private static final String CLIENT = "bridge-test";
    private static final String CALLBACK = "http://127.0.0.1:8090/callback";
    private static final String RESOURCE = "http://127.0.0.1:8082/mcp";
    private static final String OAUTH_STATE = "expected&state+=1";
    private static final String VERIFIER = "abc".repeat(18);
    private static final Pattern TELEGRAM_LINK = Pattern.compile("start=mcp_([0-9a-f-]{36})");
    private static final Pattern CSRF = Pattern.compile("name=\"_csrf\" value=\"([^\"]+)\"");
    private static final UUID ACTOR = UUID.randomUUID();
    private static final UUID TOURNAMENT = UUID.randomUUID();
    private static final long TELEGRAM_ID = 123456L;

    @LocalServerPort
    private int port;
    @MockitoBean
    private UserIdentityService identities;
    @MockitoBean
    private TournamentService tournaments;
    @MockitoBean
    private TournamentResultService results;
    @MockitoBean
    private TelegramClient telegramBotClient;
    @Autowired
    private McpTelegramConsentHandler telegramConsent;
    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private McpProperties properties;
    @Autowired
    private RegisteredClientRepository clients;

    private final ObjectMapper json = new ObjectMapper();
    private HttpClient browser;

    @BeforeEach
    public void browser() {
        browser = HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
        ExternalIdentity identity = new ExternalIdentity(IdentityProvider.TELEGRAM, Long.toString(TELEGRAM_ID));
        when(identities.getTournamentContexts(List.of(identity)))
                .thenReturn(Map.of(identity, new UserTournamentContextDto(ACTOR, null, null)));
    }

    @Test
    public void grantsReadAfterTelegramConsentToRequestingBrowserAndPkceClient() throws Exception {
        HttpResponse<String> unauthenticated = get(browser, McpRoutes.MCP);
        assertEquals(401, unauthenticated.statusCode());
        String challenge = unauthenticated.headers().firstValue("WWW-Authenticate").orElseThrow();
        assertTrue(challenge.contains(McpRoutes.RESOURCE_METADATA_ROOT + "\""));
        assertEquals(1, challenge.split("resource_metadata=", -1).length - 1);
        assertTrue(challenge.contains("scope=\"" + McpSecurity.READ_SCOPE + "\""));
        assertEquals(RESOURCE, json.readTree(get(browser, McpRoutes.RESOURCE_METADATA_ROOT).body()).path("resource").asText());
        assertEquals(RESOURCE, json.readTree(get(browser, McpRoutes.RESOURCE_METADATA).body()).path("resource").asText());
        assertEquals(McpSecurity.READ_SCOPE, json.readTree(get(browser, "/.well-known/oauth-authorization-server").body())
                .path("scopes_supported").get(0).asText());

        assertEquals(McpRoutes.LOGIN, location(get(browser, authorize(McpSecurity.READ_SCOPE, CALLBACK))));
        HttpResponse<String> login = get(browser, McpRoutes.LOGIN);
        assertTrue(login.body().contains("Продолжить в Telegram"));
        String requestId = capture(TELEGRAM_LINK, login.body());
        TelegramClient telegram = mock(TelegramClient.class);
        startInTelegram(requestId, telegram);
        verify(telegram).execute(any(SendMessage.class));

        decideInTelegram("allow", requestId, TELEGRAM_ID + 1, telegram);
        assertEquals(204, get(browser, McpRoutes.LOGIN_STATE).statusCode());
        decideInTelegram("allow", requestId, TELEGRAM_ID, telegram);
        assertEquals(410, get(HttpClient.newHttpClient(), McpRoutes.LOGIN).statusCode());
        assertEquals(200, get(browser, McpRoutes.LOGIN_STATE).statusCode());
        HttpResponse<String> approved = get(browser, McpRoutes.LOGIN);
        assertTrue(approved.body().contains("Доступ разрешён для аккаунта &lt;Судья&gt;"));
        assertTrue(approved.body().contains("src=\"" + McpRoutes.COMPLETE_LOGIN_SCRIPT + "\" defer"));
        assertTrue(approved.headers().firstValue("Content-Security-Policy").orElseThrow()
                .contains("form-action 'self' http://127.0.0.1:8090;"));
        assertTrue(get(browser, McpRoutes.COMPLETE_LOGIN_SCRIPT).body().contains("form.requestSubmit()"));
        assertEquals(403, form(browser, McpRoutes.COMPLETE_LOGIN, Map.of()).statusCode());
        HttpResponse<String> completion = form(browser, McpRoutes.COMPLETE_LOGIN, Map.of("_csrf", capture(CSRF, approved.body())));
        assertEquals(303, completion.statusCode());
        HttpResponse<String> authorized = get(browser, location(completion));
        assertEquals(302, authorized.statusCode(), authorized.body());
        URI callback = URI.create(location(authorized));
        assertTrue(callback.toString().startsWith(CALLBACK + "?"));
        assertFalse(callback.getRawQuery().contains("error="), callback::toString);
        assertEquals(OAUTH_STATE, parameter(callback, "state"));
        String code = parameter(callback, "code");
        assertFalse(code.isBlank());

        assertEquals(400, exchange(code, VERIFIER, "https://another.example/mcp").statusCode());
        HttpResponse<String> token = exchange(code, VERIFIER, RESOURCE);
        assertEquals(200, token.statusCode(), token.body());
        JsonNode issuedToken = json.readTree(token.body());
        assertEquals(McpSecurity.READ_SCOPE, issuedToken.path("scope").asText());
        assertFalse(issuedToken.has("expires_in"));
        String accessToken = issuedToken.path("access_token").asText();

        McpAuthorizations afterRestart = new McpAuthorizations(jdbc, clients);
        OAuth2Authorization restored = afterRestart.findByToken(accessToken, OAuth2TokenType.ACCESS_TOKEN);
        assertNull(restored.getAccessToken().getToken().getExpiresAt());
        assertEquals(1, jdbc.sql("UPDATE mcp_access_tokens SET issued_at = now() - INTERVAL '30 days' WHERE authorization_id = ?")
                .param(restored.getId()).update());
        assertEquals(ACTOR.toString(), new McpSecurity().mcpIntrospector(properties, afterRestart).introspect(accessToken).getName());

        String initialize = """
                {"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-11-25",
                "capabilities":{},"clientInfo":{"name":"pilot-test","version":"1"}}}
                """;
        assertEquals(200, rpc(accessToken, initialize, null).statusCode());
        assertEquals(403, rpc(accessToken, initialize, "https://another.example").statusCode());
        JsonNode tools = json.readTree(rpc(accessToken, "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}", null).body())
                .path("result").path("tools");
        assertEquals(3, tools.size());
        assertEquals("list_my_tournaments", tools.get(0).path("name").asText());

        TournamentDto tournament = new TournamentDto(TOURNAMENT, ACTOR, List.of(ACTOR), "MP", 24, 6, "Тест",
                TournamentStatus.STARTED, true);
        when(tournaments.getCurrentTournaments(ACTOR)).thenReturn(new CurrentTournamentsDto(null,
                new CurrentTournamentsDto.TournamentDetails(tournament, new TournamentPlayers(List.of(), List.of(), TOURNAMENT))));
        HttpResponse<String> tool = rpc(accessToken, """
                {"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"list_my_tournaments","arguments":{}}}
                """, null);
        assertEquals(TOURNAMENT.toString(), json.readTree(tool.body()).path("result").path("structuredContent")
                .path("director").path("id").asText(), tool.body());
        verify(tournaments).getCurrentTournaments(ACTOR);

        when(results.getResults(ACTOR, TOURNAMENT)).thenReturn(new TournamentResultsDto(tournament, List.of()));
        HttpResponse<String> standings = rpc(accessToken, """
                {"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"get_pair_tournament_results",
                 "arguments":{"tournamentId":"%s"}}}
                """.formatted(TOURNAMENT), null);
        assertTrue(json.readTree(standings.body()).path("result").path("structuredContent").path("standings").isArray());
        verify(results).getResults(ACTOR, TOURNAMENT);

        when(tournaments.getAllPlayers(ACTOR, TOURNAMENT))
                .thenThrow(new TournamentAccessException(TOURNAMENT, TournamentAccessException.Reason.DIRECTOR_REQUIRED));
        HttpResponse<String> denied = rpc(accessToken, """
                {"jsonrpc":"2.0","id":5,"method":"tools/call","params":{"name":"list_tournament_players",
                 "arguments":{"tournamentId":"%s"}}}
                """.formatted(TOURNAMENT), null);
        assertEquals("DIRECTOR_REQUIRED", json.readTree(denied.body()).path("result").path("structuredContent")
                .path("code").asText());
        assertEquals(400, exchange(code, VERIFIER, RESOURCE).statusCode());
        assertEquals(401, rpc(accessToken, initialize, null).statusCode());
        assertThrows(BadOpaqueTokenException.class, () -> new McpSecurity().mcpIntrospector(properties, afterRestart).introspect(accessToken));
    }

    @Test
    public void hintsSendOneTelegramPromptAndCompleteOnTheOriginalBrowser() throws Exception {
        String username = "director_pilot";
        ExternalIdentity identity = new ExternalIdentity(IdentityProvider.TELEGRAM, Long.toString(TELEGRAM_ID));
        when(identities.findLinkedAccount(IdentityProvider.TELEGRAM, username)).thenReturn(Optional.of(identity));
        ChatFullInfo chat = mock(ChatFullInfo.class);
        when(chat.getType()).thenReturn("private");
        when(chat.getUserName()).thenReturn(username);
        when(chat.getFirstName()).thenReturn("Судья");
        when(telegramBotClient.execute(any(GetChat.class))).thenReturn(chat);

        assertEquals(McpRoutes.LOGIN, location(get(browser,
                authorize(McpSecurity.READ_SCOPE + " " + McpSecurity.WRITE_SCOPE, CALLBACK)
                        + "&login_hint=" + encode("@Director_Pilot"))));
        String waiting = get(browser, McpRoutes.LOGIN).body();
        assertTrue(waiting.contains("data-send-immediately"));
        assertTrue(waiting.contains("value=\"@director_pilot\""));
        assertEquals(204, get(browser, McpRoutes.LOGIN_STATE).statusCode());
        String requestId = capture(TELEGRAM_LINK, waiting);
        Map<String, String> notification = Map.of("_csrf", capture(CSRF, waiting), "username", "@director_pilot");
        assertEquals(403, form(browser, McpRoutes.SEND_LOGIN, Map.of("username", username)).statusCode());
        assertEquals(McpRoutes.LOGIN, location(form(browser, McpRoutes.SEND_LOGIN, notification)));
        assertEquals(McpRoutes.LOGIN, location(form(browser, McpRoutes.SEND_LOGIN, notification)));
        verify(telegramBotClient).execute(any(GetChat.class));
        verify(telegramBotClient).execute(any(SendMessage.class));
        assertFalse(get(browser, McpRoutes.LOGIN).body().contains("data-send-immediately"));

        decideInTelegram("allow", requestId, TELEGRAM_ID + 1, telegramBotClient);
        assertEquals(204, get(browser, McpRoutes.LOGIN_STATE).statusCode());
        decideInTelegram("allow", requestId, TELEGRAM_ID, telegramBotClient);
        assertEquals(200, get(browser, McpRoutes.LOGIN_STATE).statusCode());
        assertEquals(410, get(HttpClient.newHttpClient(), McpRoutes.LOGIN_STATE).statusCode());
        String approved = get(browser, McpRoutes.LOGIN).body();
        HttpResponse<String> resume = form(browser, McpRoutes.COMPLETE_LOGIN, Map.of("_csrf", capture(CSRF, approved)));
        String code = parameter(URI.create(location(get(browser, location(resume)))), "code");
        HttpResponse<String> token = exchange(code, VERIFIER, RESOURCE);
        assertEquals(200, token.statusCode());
        assertEquals(Set.of(McpSecurity.READ_SCOPE, McpSecurity.WRITE_SCOPE),
                Set.of(json.readTree(token.body()).path("scope").asText().split(" ")));
    }

    @Test
    public void doesNotNotifyTheFormerOwnerOfATelegramUsername() throws Exception {
        String username = "former_alias";
        ExternalIdentity identity = new ExternalIdentity(IdentityProvider.TELEGRAM, Long.toString(TELEGRAM_ID + 2));
        when(identities.findLinkedAccount(IdentityProvider.TELEGRAM, username)).thenReturn(Optional.of(identity));
        when(identities.getTournamentContexts(List.of(identity)))
                .thenReturn(Map.of(identity, new UserTournamentContextDto(ACTOR, null, null)));
        ChatFullInfo chat = mock(ChatFullInfo.class);
        when(chat.getType()).thenReturn("private");
        when(chat.getUserName()).thenReturn("different_alias");
        when(telegramBotClient.execute(any(GetChat.class))).thenReturn(chat);

        assertEquals(McpRoutes.LOGIN, location(get(browser, authorize(McpSecurity.READ_SCOPE, CALLBACK))));
        String waiting = get(browser, McpRoutes.LOGIN).body();
        assertEquals(McpRoutes.LOGIN, location(form(browser, McpRoutes.SEND_LOGIN,
                Map.of("_csrf", capture(CSRF, waiting), "username", username))));
        verify(telegramBotClient).execute(any(GetChat.class));
        verify(telegramBotClient, never()).execute(any(SendMessage.class));
        assertEquals(204, get(browser, McpRoutes.LOGIN_STATE).statusCode());
        assertTrue(get(browser, McpRoutes.LOGIN).body().contains("Продолжить в Telegram"));
    }

    @Test
    public void rejectsWriteUnregisteredCallbackAndTelegramDenial() throws Exception {
        HttpResponse<String> untrustedRedirect = get(browser, authorize(McpSecurity.READ_SCOPE, "https://another.example/callback"));
        assertEquals(400, untrustedRedirect.statusCode());
        assertTrue(untrustedRedirect.headers().firstValue("Location").isEmpty());
        assertEquals("invalid_scope", parameter(URI.create(location(get(browser, authorize("bridge:write", CALLBACK)))), "error"));
        assertEquals(McpRoutes.LOGIN, location(get(browser, authorize(McpSecurity.READ_SCOPE, CALLBACK))));
        String requestId = capture(TELEGRAM_LINK, get(browser, McpRoutes.LOGIN).body());
        TelegramClient telegram = mock(TelegramClient.class);
        startInTelegram(requestId, telegram);
        decideInTelegram("deny", requestId, TELEGRAM_ID, telegram);
        HttpResponse<String> denied = get(browser, McpRoutes.LOGIN);
        URI returned = URI.create(location(denied));
        assertTrue(returned.toString().startsWith(CALLBACK + "?"));
        assertEquals("access_denied", parameter(returned, "error"));
        assertEquals(OAUTH_STATE, parameter(returned, "state"));
        assertEquals(410, get(browser, McpRoutes.LOGIN).statusCode());
    }

    private String authorize(String scope, String callback) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(VERIFIER.getBytes(StandardCharsets.US_ASCII));
        return McpRoutes.AUTHORIZE + "?response_type=code&client_id=" + CLIENT + "&redirect_uri=" + encode(callback)
                + "&scope=" + encode(scope) + "&state=" + encode(OAUTH_STATE) + "&resource=" + encode(RESOURCE)
                + "&code_challenge_method=S256&code_challenge=" + Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
    }

    private void startInTelegram(String requestId, TelegramClient client) throws Exception {
        Update update = mock(Update.class);
        Message message = privateChat(TELEGRAM_ID);
        when(message.getText()).thenReturn("/start mcp_" + requestId);
        when(update.hasMessage()).thenReturn(true);
        when(update.getMessage()).thenReturn(message);
        assertTrue(telegramConsent.canHandle(update));
        telegramConsent.handle(update, client);
    }

    private static Message privateChat(long telegramId) {
        Message message = mock(Message.class);
        User user = mock(User.class);
        when(user.getId()).thenReturn(telegramId);
        when(user.getFirstName()).thenReturn("<Судья>");
        when(message.getChatId()).thenReturn(telegramId);
        when(message.getFrom()).thenReturn(user);
        return message;
    }

    private void decideInTelegram(String action, String requestId, long telegramId, TelegramClient client) throws Exception {
        Update update = mock(Update.class);
        Message message = privateChat(telegramId);
        CallbackQuery callback = mock(CallbackQuery.class);
        User sender = message.getFrom();
        when(callback.getId()).thenReturn("callback-1");
        when(callback.getFrom()).thenReturn(sender);
        when(callback.getMessage()).thenReturn(message);
        when(callback.getData()).thenReturn("mcp:" + action + ":" + requestId);
        when(update.hasCallbackQuery()).thenReturn(true);
        when(update.getCallbackQuery()).thenReturn(callback);
        assertTrue(telegramConsent.canHandle(update));
        telegramConsent.handle(update, client);
    }

    private HttpResponse<String> exchange(String code, String verifier, String resource) throws Exception {
        return form(HttpClient.newHttpClient(), McpRoutes.TOKEN, Map.of("grant_type", "authorization_code",
                "code", code, "code_verifier", verifier, "redirect_uri", CALLBACK, "client_id", CLIENT, "resource", resource));
    }

    private HttpResponse<String> rpc(String token, String payload, String origin) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(url(McpRoutes.MCP)).header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json").header("Accept", "application/json, text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString(payload));
        if (origin != null) request.header("Origin", origin);
        return browser.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(HttpClient client, String path) throws Exception {
        return client.send(HttpRequest.newBuilder(url(path)).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> form(HttpClient client, String path, Map<String, String> parameters) throws Exception {
        String body = String.join("&", parameters.entrySet().stream()
                .map(item -> encode(item.getKey()) + "=" + encode(item.getValue())).toList());
        return client.send(HttpRequest.newBuilder(url(path)).header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private URI url(String path) {
        return URI.create("http://127.0.0.1:" + port + path);
    }

    private static String location(HttpResponse<String> response) {
        return response.headers().firstValue("Location").orElseThrow(() -> new AssertionError(response.toString() + " " + response.body()));
    }

    private static String parameter(URI uri, String name) {
        for (String part : uri.getRawQuery().split("&")) {
            if (part.startsWith(name + "=")) return URLDecoder.decode(part.substring(name.length() + 1), StandardCharsets.UTF_8);
        }
        throw new AssertionError("Missing query parameter " + name);
    }

    private static String encode(String text) {
        return URLEncoder.encode(text, StandardCharsets.UTF_8);
    }

    private static String capture(Pattern pattern, String text) {
        Matcher match = pattern.matcher(text);
        assertTrue(match.find(), () -> "Expected " + pattern + " in " + text);
        return match.group(1);
    }

    @TestComponent
    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @Import({McpSecurity.class, McpLoginRequests.class, McpLoginController.class, McpTelegramConsentHandler.class,
            McpTransportConfiguration.class, McpReadTools.class})
    public static class TestApp {}
}
