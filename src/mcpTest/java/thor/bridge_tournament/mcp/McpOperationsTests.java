package thor.bridge_tournament.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.BridgeTournamentApplication;
import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.domain.settings.SettingKey;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.board.RawBoardEntry;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.input.TournamentBoardEntryService;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.core.port.input.UserSettingsService;
import thor.bridge_tournament.mcp.auth.McpPendingProfile;
import thor.bridge_tournament.mcp.auth.McpSecurity;
import thor.bridge_tournament.mcp.write.McpChangeApprovals;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@ActiveProfiles({"test", "mcp"})
@SpringBootTest(classes = BridgeTournamentApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"telegrambots.enabled=false", "bot.token=test-token", "bot.username=BridgeTestBot"})
public class McpOperationsTests {
    private static final AtomicLong NEXT_TELEGRAM = new AtomicLong(37_000_000L);
    private final HttpClient http = HttpClient.newHttpClient();
    private final ObjectMapper json = new ObjectMapper();

    @LocalServerPort
    private int port;
    @Autowired
    private UserIdentityService identities;
    @Autowired
    private UserSettingsService settings;
    @Autowired
    private TournamentService tournaments;
    @Autowired
    private TournamentBoardEntryService entries;
    @Autowired
    private McpChangeApprovals approvals;
    @Autowired
    private OAuth2AuthorizationService authorizations;
    @Autowired
    private RegisteredClientRepository clients;
    @Autowired
    private McpProperties properties;
    @MockitoBean
    private TelegramClient telegram;

    @Test
    public void writeScopeAndTelegramApprovalAreBothRequiredAndApprovedRetryDoesNotApplyTwice() throws Exception {
        Actor actor = register();
        String reader = token(actor.id().toString(), false);
        String writer = token(actor.id().toString(), true);
        Map<String, Object> initial = Map.of("name", "Проверка запуска", "mode", "free", "scoring", "IMP", "idempotency_key", "replay");
        assertEquals("WRITE_SCOPE_REQUIRED", tool(reader, "create_tournament", initial).path("code").asText());
        JsonNode created = tool(writer, "create_tournament", initial);
        assertEquals("CREATED", created.path("status").asText(), created::toString);
        assertEquals(created, tool(writer, "create_tournament", initial));
        UUID tournament = tournaments.getCurrentTournaments(actor.id()).directorTournament().tournament().id();
        Map<String, Object> target = Map.of("tournament_id", tournament);
        assertEquals("CONFIRMATION_REQUIRED", tool(writer, "start_tournament", target).path("code").asText());

        JsonNode preview = tool(reader, "preview_change", Map.of("operation", "start_tournament", "arguments", target));
        assertTrue(preview.path("confirmationRequired").asBoolean());
        UUID confirmation = UUID.fromString(preview.path("confirmation_token").asText());
        assertEquals("CREATED", tool(reader, "get_tournament_context", target).path("tournament").path("status").asText());
        assertEquals("WRITE_SCOPE_REQUIRED", tool(reader, "request_change_confirmation", Map.of("confirmation_token", confirmation))
                .path("code").asText());
        assertEquals("PENDING", tool(writer, "request_change_confirmation", Map.of("confirmation_token", confirmation))
                .path("status").asText());
        assertFalse(approvals.decide(confirmation, actor.telegramId() + 1, true));

        Map<String, Object> confirmed = Map.of("tournament_id", tournament, "confirmation_token", confirmation);
        assertEquals("CONFIRMATION_REQUIRED", tool(writer, "start_tournament", confirmed).path("code").asText());
        assertTrue(approvals.decide(confirmation, actor.telegramId(), true));
        JsonNode started = tool(writer, "start_tournament", confirmed);
        assertEquals("STARTED", started.path("tournament").path("status").asText(), started::toString);
        assertEquals(started, tool(writer, "start_tournament", confirmed));
        JsonNode events = tool(reader, "list_tournament_events", target).path("items");
        assertEquals(3, events.size(), events::toString);
        assertEquals("TOURNAMENT_STATUS_CHANGED", events.get(0).path("kind").asText());
    }

    @Test
    public void changingTheRosterInvalidatesAnApprovedPlan() throws Exception {
        Actor actor = register();
        Actor participant = register();
        tournaments.createTournament(actor.id(), null, "MP", "Изменение состава", null, false);
        UUID tournament = tournaments.getCurrentTournaments(actor.id()).directorTournament().tournament().id();
        String writer = token(actor.id().toString(), true);
        Map<String, Object> target = Map.of("tournament_id", tournament);
        UUID confirmation = UUID.fromString(tool(writer, "preview_change", Map.of("operation", "start_tournament", "arguments", target))
                .path("confirmation_token").asText());
        tool(writer, "request_change_confirmation", Map.of("confirmation_token", confirmation));
        assertTrue(approvals.decide(confirmation, actor.telegramId(), true));
        tournaments.addPlayer(actor.id(), participant.id());
        assertEquals("PREVIEW_STALE", tool(writer, "start_tournament", Map.of("tournament_id", tournament, "confirmation_token", confirmation))
                .path("code").asText());
        assertEquals("CREATED", tool(writer, "get_tournament_context", target).path("tournament").path("status").asText());
    }

    @Test
    public void personalSettingControlsMcpConfirmationWithoutChangingWriteScope() throws Exception {
        Actor actor = register();
        String writer = token(actor.id().toString(), true);
        String reader = token(actor.id().toString(), false);
        String key = SettingKey.CONFIRM_MCP_CHANGES.name();
        assertEquals(true, settings.getSetting(actor.id(), key).value());
        assertTrue(callTool(writer, "set_my_setting", Map.of("key", "confirm_mcp_changes", "value", false))
                .path("isError").asBoolean());
        assertEquals(true, settings.getSetting(actor.id(), key).value());

        tournaments.createTournament(actor.id(), null, "IMP", "Управление подтверждением MCP", null, false);
        UUID tournament = tournaments.getCurrentTournaments(actor.id()).directorTournament().tournament().id();
        Map<String, Object> target = Map.of("tournament_id", tournament);
        Map<String, Object> previewStart = Map.of("operation", "start_tournament", "arguments", target);
        JsonNode pending = tool(writer, "preview_change", previewStart);
        assertTrue(pending.path("confirmationRequired").asBoolean());

        settings.setSetting(actor.id(), key, "false");
        JsonNode preview = tool(writer, "preview_change", previewStart);
        assertFalse(preview.path("confirmationRequired").asBoolean());
        assertFalse(preview.hasNonNull("confirmation_token"));
        assertEquals("CONFIRMATIONS_DISABLED", tool(writer, "request_change_confirmation",
                Map.of("confirmation_token", pending.path("confirmation_token").asText())).path("code").asText());
        assertEquals("WRITE_SCOPE_REQUIRED", tool(reader, "start_tournament", target).path("code").asText());
        assertEquals("STARTED", tool(writer, "start_tournament", target).path("tournament").path("status").asText());

        settings.setSetting(actor.id(), key, "true");
        assertEquals("CONFIRMATION_REQUIRED", tool(writer, "publish_preliminary_results", target).path("code").asText());
    }

    @Test
    public void confirmedUnregisteredTelegramIdentityCanSaveItsOwnProfile() throws Exception {
        long telegramId = NEXT_TELEGRAM.incrementAndGet();
        String writer = token(McpPendingProfile.PREFIX + telegramId, true);
        JsonNode result = tool(writer, "save_my_profile", Map.of("first_name", "Кирилл", "surname", "Пилотов"));
        UUID user = UUID.fromString(result.path("user_id").asText());
        assertEquals(user.toString(), tool(writer, "get_my_context", Map.of()).path("profile").path("id").asText());
        assertEquals(user, identities.getTournamentContexts(List.of(identity(telegramId))).get(identity(telegramId)).userId());
    }

    @Test
    public void directorCorrectionCannotOverwriteANewerResultAndLinkedBoardIsPrivate() throws Exception {
        Actor director = register();
        Actor outsider = register();
        String writer = token(director.id().toString(), true);
        tournaments.createTournament(director.id(), null, "IMP", "Проверка протокола", null, false);
        UUID tournament = tournaments.getCurrentTournaments(director.id()).directorTournament().tournament().id();
        tournaments.addPair(director.id(), register().id(), register().id());
        tournaments.addPair(director.id(), register().id(), register().id());
        List<PairDto> pairs = tournaments.getAllPlayers(director.id(), tournament).pairs();
        PairDto ns = pairs.getFirst();
        PairDto ew = pairs.getLast();
        tournaments.startTournament(director.id(), tournament);

        Map<String, Object> initial = Map.of("tournament_id", tournament, "board_number", 1,
                "meeting", Map.of("ns_pair_id", ns.id(), "ew_pair_id", ew.id()),
                "entry", Map.of("contract", "pass", "result", 0));
        JsonNode saved = tool(writer, "save_director_result", initial);
        assertTrue(saved.hasNonNull("entry_id"), saved::toString);
        String player = token(ns.firstPlayer().id().toString(), true);
        JsonNode invalidDecision = callTool(player, "respond_to_confirmation", Map.of("tournament_id", tournament,
                "entry_id", saved.path("entry_id").asText(), "expected_revision", saved.path("revision").asInt(),
                "decision", "approvee"));
        assertTrue(invalidDecision.path("isError").asBoolean(), invalidDecision::toString);
        assertTrue(invalidDecision.path("content").get(0).path("text").asText().contains("/decision"));
        Map<String, Object> correction = new LinkedHashMap<>(initial);
        correction.put("entry", Map.of("contract", "4S", "declarer", "N", "lead", "CK", "result", 0));
        JsonNode preview = tool(writer, "preview_change", Map.of("operation", "save_director_result", "arguments", correction));
        assertTrue(preview.path("confirmationRequired").asBoolean(), preview::toString);
        UUID confirmation = UUID.fromString(preview.path("confirmation_token").asText());
        tool(writer, "request_change_confirmation", Map.of("confirmation_token", confirmation));
        assertTrue(approvals.decide(confirmation, director.telegramId(), true));
        entries.addTournamentBoardEntryByTd(director.id(), 1, new RawBoardEntry("3NT", "W", "H2", 1),
                ns.firstPlayer().id(), ew.firstPlayer().id());
        correction.put("confirmation_token", confirmation);
        assertEquals("PREVIEW_STALE", tool(writer, "save_director_result", correction).path("code").asText());

        JsonNode protocol = tool(writer, "get_board_protocol", Map.of("board_ref", Map.of("tournament_id", tournament, "board_number", 1)));
        JsonNode board = protocol.path("board");
        assertTrue(board.path("id").isIntegralNumber(), protocol::toString);
        assertEquals("PARTICIPANT_REQUIRED", tool(token(outsider.id().toString(), false), "get_board_protocol",
                Map.of("board_ref", Map.of("board_id", board.path("id").asInt()))).path("code").asText());
    }

    private Actor register() {
        long telegramId = NEXT_TELEGRAM.incrementAndGet();
        return new Actor(identities.register(identity(telegramId), new UserDto(null, null, "Иван", "Тестов", null)), telegramId);
    }

    private static ExternalIdentity identity(long telegramId) {
        return new ExternalIdentity(IdentityProvider.TELEGRAM, Long.toString(telegramId));
    }

    private String token(String subject, boolean writable) {
        RegisteredClient client = clients.findByClientId(properties.clientId());
        String value = UUID.randomUUID().toString();
        Instant now = Instant.now();
        Set<String> scopes = writable ? Set.of(McpSecurity.READ_SCOPE, McpSecurity.WRITE_SCOPE) : Set.of(McpSecurity.READ_SCOPE);
        OAuth2AccessToken access = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, value, now, now.plusSeconds(1800), scopes);
        authorizations.save(OAuth2Authorization.withRegisteredClient(client).principalName(subject)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE).authorizedScopes(scopes)
                .token(access, metadata -> metadata.put(OAuth2Authorization.Token.CLAIMS_METADATA_NAME,
                        Map.of("aud", List.of(properties.resource()), "sub", subject))).build());
        return value;
    }

    private JsonNode tool(String token, String name, Map<String, Object> arguments) throws Exception {
        JsonNode reply = callTool(token, name, arguments);
        JsonNode result = reply.path("structuredContent");
        assertFalse(result.isMissingNode(), reply::toString);
        return result;
    }

    private JsonNode callTool(String token, String name, Map<String, Object> arguments) throws Exception {
        String payload = json.writeValueAsString(Map.of("jsonrpc", "2.0", "id", 1, "method", "tools/call",
                "params", Map.of("name", name, "arguments", arguments)));
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/mcp"))
                .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString(payload)).build();
        HttpResponse<String> reply = http.send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, reply.statusCode(), reply.body());
        return json.readTree(reply.body()).path("result");
    }

    private record Actor(UUID id, long telegramId) {}
}
