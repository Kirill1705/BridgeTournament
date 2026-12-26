package thor.bridge_tournament.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationEventPublisher;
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
import thor.bridge_tournament.core.port.output.ConfirmationSender;
import thor.bridge_tournament.core.port.output.ConfirmationSender.DirectorInvitation;
import thor.bridge_tournament.mcp.auth.McpAuthorizations;
import thor.bridge_tournament.mcp.auth.McpPendingProfile;
import thor.bridge_tournament.mcp.auth.McpSecurity;
import thor.bridge_tournament.mcp.write.McpChangeApprovals;
import thor.bridge_tournament.presentation.telegram.TelegramAccountTransferred;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@ActiveProfiles({"test", "mcp"})
@SpringBootTest(classes = BridgeTournamentApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"bridge.double-dummy.disabled=false", "telegrambots.enabled=false", "bot.token=test-token", "bot.username=BridgeTestBot"})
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
    private McpAuthorizations authorizations;
    @Autowired
    private ApplicationEventPublisher events;
    @MockitoBean
    private TelegramClient telegram;
    @MockitoBean
    private ConfirmationSender invitations;

    @Test
    public void accountChangeRevokesReplacedSubjectsAndKeepsTheSourceProfileToken() {
        Actor source = register();
        Actor target = register();
        String sourceToken = token(source.id().toString(), true);
        String targetToken = token(target.id().toString(), true);
        String pendingToken = token(McpPendingProfile.PREFIX + target.telegramId(), true);

        events.publishEvent(new TelegramAccountTransferred(source.telegramId(), target.telegramId(), "new_profile", Optional.of(target.id())));

        assertTrue(authorizations.find(sourceToken).isPresent());
        assertFalse(authorizations.find(targetToken).isPresent());
        assertFalse(authorizations.find(pendingToken).isPresent());
    }

    @Test
    public void writeScopeAndTelegramApprovalAreBothRequiredAndApprovedRetryDoesNotApplyTwice() throws Exception {
        Actor actor = register();
        settings.setSetting(actor.id(), SettingKey.CONFIRM_MCP_CHANGES.name(), "true");
        String reader = token(actor.id().toString(), false);
        String writer = token(actor.id().toString(), true);
        Map<String, Object> initial = Map.of("name", "Проверка запуска", "scoring", "IMP", "idempotency_key", "replay");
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
        settings.setSetting(actor.id(), SettingKey.CONFIRM_MCP_CHANGES.name(), "true");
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
        assertEquals(false, settings.getSetting(actor.id(), key).value());
        assertTrue(callTool(writer, "set_my_setting", Map.of("key", "confirm_mcp_changes", "value", true))
                .path("isError").asBoolean());
        assertEquals(false, settings.getSetting(actor.id(), key).value());

        tournaments.createTournament(actor.id(), null, "IMP", "Управление подтверждением MCP", null, false);
        UUID tournament = tournaments.getCurrentTournaments(actor.id()).directorTournament().tournament().id();
        Map<String, Object> target = Map.of("tournament_id", tournament);
        Map<String, Object> previewStart = Map.of("operation", "start_tournament", "arguments", target);
        assertFalse(tool(writer, "preview_change", previewStart).path("confirmationRequired").asBoolean());
        settings.setSetting(actor.id(), key, "true");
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
        settings.setSetting(director.id(), SettingKey.CONFIRM_MCP_CHANGES.name(), "true");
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

        settings.setSetting(director.id(), SettingKey.CONFIRM_MCP_CHANGES.name(), "false");
        JsonNode swapped = tool(writer, "swap_board_axes", Map.of("tournament_id", tournament, "board_number", 1,
                "first_pair_id", ns.id(), "second_pair_id", ew.id()));
        assertTrue(swapped.path("result_changed").asBoolean(), swapped::toString);
        assertFalse(swapped.path("schedule_changed").asBoolean());
        JsonNode withdrawal = tool(writer, "withdraw_board_from_movement", Map.of("tournament_id", tournament,
                "board_number", 1, "pair_id", ns.id()));
        assertTrue(withdrawal.path("removedExistingResult").asBoolean(), withdrawal::toString);
    }

    @Test
    public void teamTemplateCanBePlannedThroughMcpBeforeStartAndViewedInBothRoles() throws Exception {
        Actor director = register();
        String writer = token(director.id().toString(), true);
        UUID tournament = UUID.fromString(tool(writer, "create_tournament", Map.of(
                "name", "Командное движение MCP", "scoring", "IMP")).path("id").asText());
        Map<String, Object> target = Map.of("tournament_id", tournament);
        for (int i = 0; i < 4; i++) {
            tournaments.addPair(director.id(), register().id(), register().id());
        }
        List<PairDto> pairs = tournaments.getAllPlayers(director.id(), tournament).pairs();
        tool(writer, "set_tournament_setting", Map.of("tournament_id", tournament, "key", "teams_enabled", "value", true));
        for (int index = 0; index < pairs.size(); index += 2) {
            JsonNode team = tool(writer, "register_team_as_director", Map.of("tournament_id", tournament,
                    "first_pair_id", pairs.get(index).id(), "second_pair_id", pairs.get(index + 1).id(), "name", "Команда " + index));
            assertTrue(team.isArray(), team::toString);
        }

        Map<String, Object> template = Map.of("template", Map.of(
                "type", "team_round_robin", "pairs_count", 4, "rounds_count", 2, "description", "Ответные столы по турам",
                "meetings", List.of(templateSeat(1, 3, 1, 1, 0), templateSeat(4, 2, 2, 1, 1),
                        templateSeat(1, 3, 2, 2, 0), templateSeat(4, 2, 1, 2, 1))));
        settings.setSetting(director.id(), SettingKey.CONFIRM_MCP_CHANGES.name(), "true");
        JsonNode preview = tool(writer, "preview_change", Map.of("operation", "save_my_movement_template", "arguments", template));
        assertTrue(preview.path("confirmationRequired").asBoolean(), preview::toString);
        assertTrue(preview.path("summary").asText().contains("повторно"), preview::toString);

        settings.setSetting(director.id(), SettingKey.CONFIRM_MCP_CHANGES.name(), "false");
        assertTrue(tool(writer, "save_my_movement_template", template).path("saved").asBoolean());
        Map<String, Object> filters = Map.of("pairs_count", 4, "rounds_count", 2, "team", true);
        String search = "search_movement_templates";
        JsonNode found = tool(writer, search, filters).path("items").get(0);
        assertTrue(found.path("personal").asBoolean(), found::toString);
        assertEquals("Ответные столы по турам", found.path("description").asText());
        String another = token(register().id().toString(), false);
        Map<String, Object> selection = Map.of("template_id", found.path("template_id").asText());
        JsonNode details = tool(writer, "get_movement_template", selection);
        assertEquals(4, details.path("meetings").size(), details::toString);
        assertEquals(1, details.path("meetings").get(0).path("board_set_number").asInt());
        assertEquals("NOT_AVAILABLE", tool(another, "get_movement_template", selection).path("code").asText());
        assertFalse(tool(another, search, filters).toString().contains(found.path("template_id").asText()));
        assertFalse(tool(writer, search, Map.of("team", false)).toString().contains(found.path("template_id").asText()));
        assertEquals("INVALID_ARGUMENT", tool(writer, search, Map.of("rounds_count", 0)).path("code").asText());
        JsonNode templates = tool(writer, "list_movement_templates", Map.of("tournament_id", tournament, "board_count", 2)).path("templates");
        assertEquals(1, templates.size(), templates::toString);
        JsonNode option = templates.get(0);
        assertEquals("team_round_robin", option.path("type").asText());
        assertEquals("Ответные столы по турам", option.path("description").asText());
        assertEquals("Иван Тестов", option.path("author").asText());
        JsonNode planned = tool(writer, "plan_tournament_movement", Map.of("tournament_id", tournament,
                "board_count", 2, "template_id", option.path("id").asText()));
        assertEquals(4, planned.path("added").size(), planned::toString);
        assertTrue(planned.path("repeated_opponents").asBoolean());
        assertEquals("CREATED", tool(writer, "get_tournament_context", target).path("tournament").path("status").asText());

        String operation = "swap_movement_pairs";
        Map<String, Object> swap = Map.of("tournament_id", tournament, "first_pair_id", pairs.get(0).id(),
                "second_pair_id", pairs.get(2).id());
        JsonNode original = tool(writer, "get_tournament_schedule", target);
        JsonNode warning = tool(writer, "preview_change", Map.of("operation", operation, "arguments", swap));
        assertTrue(warning.path("summary").asText().contains("командное движение"), warning::toString);
        assertEquals("SWAP_WARNINGS", tool(writer, operation, swap).path("code").asText());
        assertEquals(original, tool(writer, "get_tournament_schedule", target));
        Map<String, Object> accepted = new LinkedHashMap<>(swap);
        accepted.put("accept_warnings", true);
        settings.setSetting(director.id(), SettingKey.CONFIRM_MCP_CHANGES.name(), "true");
        JsonNode acceptedPreview = tool(writer, "preview_change", Map.of("operation", operation, "arguments", accepted));
        UUID approval = UUID.fromString(acceptedPreview.path("confirmation_token").asText());
        tool(writer, "request_change_confirmation", Map.of("confirmation_token", approval));
        assertTrue(approvals.decide(approval, director.telegramId(), true));
        Map<String, Object> confirmedSwap = new LinkedHashMap<>(accepted);
        confirmedSwap.put("confirmation_token", approval);
        JsonNode changed = tool(writer, operation, confirmedSwap);
        settings.setSetting(director.id(), SettingKey.CONFIRM_MCP_CHANGES.name(), "false");
        assertFalse(changed.path("warnings").isEmpty(), changed::toString);
        Map<String, String> replacements = Map.of(pairs.get(0).id().toString(), pairs.get(2).id().toString(),
                pairs.get(2).id().toString(), pairs.get(0).id().toString());
        assertTrue(changed.path("assignments").size() >= 2, changed::toString);
        JsonNode swapped = tool(writer, "get_tournament_schedule", target).path("assignments");
        for (int seat = 0; seat < swapped.size(); seat++) {
            assertTrue(swapped.get(seat).path("team").asBoolean());
            for (String side : List.of("ns_pair_id", "ew_pair_id")) {
                String originalPair = original.path("assignments").get(seat).path(side).asText();
                assertEquals(replacements.getOrDefault(originalPair, originalPair), swapped.get(seat).path(side).asText());
            }
        }
        assertTrue(tool(writer, operation, accepted).has("assignments"));
        JsonNode full = tool(writer, "get_tournament_schedule", target);
        assertEquals(4, full.path("assignments").size(), full::toString);
        assertTrue(tool(writer, "get_tournament_schedule", Map.of("tournament_id", tournament, "format", "html"))
                .path("html").asText().contains("Командное движение MCP"));
        String player = token(pairs.getFirst().firstPlayer().id().toString(), false);
        assertEquals("DIRECTOR_REQUIRED", tool(player, "get_tournament_schedule", target).path("code").asText());
        JsonNode slot = full.path("assignments").get(0);
        JsonNode meetings = tool(player, "find_scheduled_meetings", Map.of("tournament_id", tournament,
                "ns_pair_id", slot.path("ns_pair_id").asText(), "ew_pair_id", slot.path("ew_pair_id").asText()));
        assertEquals(2, meetings.path("meetings").size(), meetings::toString);
        assertEquals(1, meetings.path("meetings").get(0).path("table").asInt());
        assertEquals("STARTED", tool(writer, "start_tournament", target).path("tournament").path("status").asText());
        assertEquals(full, tool(writer, "get_tournament_schedule", target));
        String scorer = token(pairs.stream().filter(pair -> pair.id().toString().equals(slot.path("ns_pair_id").asText()))
                .findFirst().orElseThrow().firstPlayer().id().toString(), true);
        assertTrue(tool(scorer, "detach_tournament_as_player", target).path("detached").asBoolean());
        JsonNode rejoined = tool(scorer, "join_tournament", target);
        assertEquals(slot.path("ns_pair_id").asText(), rejoined.path("pair").path("id").asText(), rejoined::toString);

        Map<String, Object> pass = Map.of("contract", "pass", "result", 0);
        JsonNode result = tool(scorer, "submit_board_result", Map.of(
                "board_ref", Map.of("tournament_id", tournament, "board_number", slot.path("board_number").asInt()), "entry", pass));
        assertTrue(result.hasNonNull("entry_id"), result::toString);
        JsonNode standalone = tool(scorer, "create_standalone_board", Map.of("board_number", 9));
        JsonNode standaloneResult = tool(scorer, "submit_board_result",
                Map.of("board_ref", standalone, "scoring", "IMP", "entry", pass));
        assertTrue(standaloneResult.hasNonNull("entry_id"), standaloneResult::toString);
    }

    @Test
    public void directorCanRestoreBothPlayersOfTheSpecifiedActivePairWithoutRecreatingIt() throws Exception {
        Actor director = register();
        Actor first = register();
        Actor second = register();
        Actor outsider = register();
        String writer = token(director.id().toString(), true);
        tournaments.createTournament(director.id(), "IMP", "Финал");
        UUID tournament = selected(director);
        tournaments.addPair(director.id(), first.id(), second.id());
        PairDto pair = tournaments.getAllPlayers(director.id()).pairs().getFirst();
        tournaments.createTournament(first.id(), "IMP", "Другой турнир");
        tournaments.detachPlayer(second.id(), tournament);

        String operation = "add_participant_as_director";
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("tournament_id", tournament);
        input.put("player_id", second.id());
        input.put("partner_id", first.id());
        input.put("active_pair_id", pair.id());
        assertEquals("TOURNAMENT_NOT_STARTED", tool(writer, operation, input).path("code").asText());
        tournaments.startTournament(director.id(), tournament);
        tournaments.createTournament(director.id(), "IMP", "Текущий");
        UUID current = selected(director);
        assertEquals("DIRECTOR_REQUIRED", tool(token(outsider.id().toString(), true), operation, input).path("code").asText());
        input.put("partner_id", outsider.id());
        assertEquals("PAIR_CHANGED", tool(writer, operation, input).path("code").asText());
        input.put("partner_id", first.id());
        input.put("active_pair_id", UUID.randomUUID());
        assertEquals("PAIR_CHANGED", tool(writer, operation, input).path("code").asText());
        assertNull(tournaments.getCurrentTournaments(first.id()).playerTournament());
        input.put("active_pair_id", pair.id());
        JsonNode result = tool(writer, operation, input);
        assertEquals(pair.id().toString(), result.path("pair_id").asText(), result::toString);
        assertTrue(result.path("already_registered").asBoolean());
        assertEquals(2, result.path("restored_bindings").asInt());
        for (Actor player : List.of(first, second)) {
            assertEquals(tournament, tournaments.getCurrentTournaments(player.id()).playerTournament().tournament().id());
        }
        assertEquals(current, selected(director));
        assertEquals(List.of(pair), tournaments.getRegistrationPlayers(tournament).pairs());
    }

    @Test
    public void directorCanWorkInAnotherTournamentAndOnlyExplicitlySwitchTheirOwnBinding() throws Exception {
        Actor owner = register();
        Actor colleague = register();
        Actor outsider = register();
        String writer = token(owner.id().toString(), true);
        String reader = token(owner.id().toString(), false);
        String other = token(outsider.id().toString(), true);
        String name = "Зимний турнир";
        tournaments.createTournament(owner.id(), "IMP", name);
        UUID first = selected(owner);
        tournaments.createTournament(owner.id(), "MP", "Летний турнир");
        UUID second = selected(owner);
        tournaments.createTournament(colleague.id(), "IMP", "Судейский");
        UUID original = selected(colleague);
        Map<String, Object> target = Map.of("tournament_id", first);
        JsonNode list = tool(reader, "list_director_tournaments", Map.of("query", "тЕсТОв", "limit", 1));
        assertEquals(second.toString(), list.path("items").get(0).path("tournament_id").asText(), list::toString);
        assertTrue(list.path("items").get(0).path("selected").asBoolean());
        assertEquals("1", list.path("next_cursor").asText());
        JsonNode byName = tool(reader, "list_director_tournaments", Map.of("query", "зимн"));
        assertEquals(1, byName.path("items").size());
        assertFalse(byName.path("items").get(0).path("selected").asBoolean());
        assertTrue(tool(other, "list_director_tournaments", Map.of()).path("items").isEmpty());
        assertTrue(tool(reader, "get_tournament_context", target).path("director").asBoolean());
        assertEquals("WRITE_SCOPE_REQUIRED", tool(reader, "switch_director_tournament", target).path("code").asText());
        assertEquals("DIRECTOR_REQUIRED", tool(other, "switch_director_tournament", target).path("code").asText());
        assertEquals("DIRECTOR_REQUIRED", tool(other, "get_tournament_schedule", target).path("code").asText());
        assertEquals("DIRECTOR_REQUIRED", tool(other, "add_tournament_director",
                Map.of("tournament_id", first, "player_id", outsider.id())).path("code").asText());

        Map<String, Object> add = Map.of("tournament_id", first, "player_id", colleague.id());
        assertTrue(tool(writer, "add_tournament_director", add).path("invitation_requested").asBoolean());
        DirectorInvitation invitation = new DirectorInvitation(first, name, colleague.id());
        verify(invitations).inviteDirector(invitation);
        assertEquals(original, selected(colleague));
        Map<String, Object> invite = Map.of("tournament_id", first, "director_id", colleague.id());
        assertEquals("invitation_requested", tool(writer, "switch_director_tournament", invite).path("outcome").asText());
        verify(invitations, times(2)).inviteDirector(invitation);
        assertEquals(original, selected(colleague));
        assertEquals("DIRECTOR_REQUIRED", tool(writer, "switch_director_tournament",
                Map.of("tournament_id", first, "director_id", outsider.id())).path("code").asText());

        JsonNode silent = tool(writer, "add_tournament_director", Map.of(
                "tournament_id", second, "player_id", colleague.id(), "invite", false));
        assertTrue(silent.path("completed").asBoolean(), silent::toString);
        assertFalse(silent.path("invitation_requested").asBoolean());
        assertEquals(original, selected(colleague));
        String colleagueWriter = token(colleague.id().toString(), true);
        Map<String, Object> setting = Map.of("tournament_id", first, "key", "teams_enabled", "value", true);
        assertTrue(tool(colleagueWriter, "set_tournament_setting", setting).path("value").asBoolean());
        assertTrue(tool(reader, "get_tournament_context", target).path("settings").path("teams_enabled").asBoolean());
        assertFalse(tool(reader, "get_tournament_context", Map.of("tournament_id", second))
                .path("settings").path("teams_enabled").asBoolean());
        assertEquals(original, selected(colleague));
        assertEquals(second, selected(owner));
        assertTrue(tool(writer, "detach_tournament_as_director", Map.of("tournament_id", second)).path("detached").asBoolean());
        assertTrue(tool(reader, "list_tournament_players", Map.of("tournamentId", first)).has("pairs"));
        assertEquals(first.toString(), tool(reader, "get_tournament_schedule", target).path("tournament_id").asText());
        assertTrue(tool(reader, "list_tournament_events", target).has("items"));
        assertTrue(tool(reader, "list_my_tournaments", Map.of()).path("director").isNull());
        settings.setSetting(owner.id(), SettingKey.CONFIRM_MCP_CHANGES.name(), "true");
        assertEquals("CONFIRMATION_REQUIRED", tool(writer, "switch_director_tournament", invite).path("code").asText());
        JsonNode proposed = tool(writer, "preview_change", Map.of("operation", "switch_director_tournament", "arguments", invite));
        assertTrue(proposed.path("confirmationRequired").asBoolean(), proposed::toString);
        UUID confirmation = UUID.fromString(proposed.path("confirmation_token").asText());
        tool(writer, "request_change_confirmation", Map.of("confirmation_token", confirmation));
        assertTrue(approvals.decide(confirmation, owner.telegramId(), true));
        Map<String, Object> confirmed = new LinkedHashMap<>(invite);
        confirmed.put("confirmation_token", confirmation);
        assertEquals("invitation_requested", tool(writer, "switch_director_tournament", confirmed).path("outcome").asText());
        verify(invitations, times(3)).inviteDirector(invitation);
        assertEquals(original, selected(colleague));
        assertTrue(tool(reader, "list_my_tournaments", Map.of()).path("director").isNull());
        assertEquals("selected", tool(writer, "switch_director_tournament", target).path("outcome").asText());
        assertEquals(first, selected(owner));
    }

    private UUID selected(Actor actor) {
        return tournaments.getCurrentTournaments(actor.id()).directorTournament().tournament().id();
    }

    @Test
    public void directorCanAnalyzeAndWithdrawOnlyTheRequestedVersionOutsideTheSelectedTournament() throws Exception {
        Actor director = register();
        String writer = token(director.id().toString(), true);
        String reader = token(director.id().toString(), false);
        tournaments.createTournament(director.id(), "IMP", "Контракты");
        UUID tournament = selected(director);
        tournaments.addPair(director.id(), register().id(), register().id());
        tournaments.addPair(director.id(), register().id(), register().id());
        List<PairDto> pairs = tournaments.getAllPlayers(director.id(), tournament).pairs();
        tournaments.createTournament(director.id(), "IMP", "Текущий");
        UUID current = selected(director);
        String pbn = """
                [Board "1"]
                [Deal "N:AQ95.Q852.KQ4.Q4 KT4.J3.T9653.A97 876.AKT97.AJ8.J5 J32.64.72.KT8632"]
                """;
        JsonNode imported = tool(writer, "import_tournament_pbn", Map.of("tournament_id", tournament, "pbn_text", pbn));
        assertEquals(1, imported.path("imported").asInt(), imported::toString);
        assertEquals("STARTED", tool(writer, "start_tournament", Map.of("tournament_id", tournament)).path("tournament").path("status").asText());
        JsonNode saved = tool(writer, "save_director_result", Map.of("tournament_id", tournament, "board_number", 1,
                "meeting", Map.of("ns_pair_id", pairs.getFirst().id(), "ew_pair_id", pairs.getLast().id()),
                "entry", Map.of("contract", "3NT", "declarer", "N", "lead", "s10", "result", 0)));
        assertTrue(saved.hasNonNull("entry_id"), saved::toString);
        Map<String, Object> ref = Map.of("board_ref", Map.of("tournament_id", tournament, "board_number", 1));
        JsonNode protocol = tool(reader, "get_board_protocol", ref);
        assertEquals(1, protocol.path("rows").size(), protocol::toString);
        int revision = saved.path("revision").asInt();
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("tournament_id", tournament);
        input.put("board_number", 1);
        input.put("entry_id", saved.path("entry_id").asText());
        input.put("expected_revision", revision);
        String player = token(pairs.getFirst().firstPlayer().id().toString(), true);
        assertEquals("DIRECTOR_REQUIRED", tool(player, "get_opening_leads", input).path("code").asText());
        JsonNode leads = tool(reader, "get_opening_leads", input);
        assertEquals("E", leads.path("leader").asText(), leads::toString);
        assertEquals(13, leads.path("results").size());
        assertEquals(1, leads.path("results").path("sT").asInt());
        assertEquals(-2, leads.path("results").path("cA").asInt());
        input.put("expected_revision", revision + 1);
        assertEquals("ENTRY_CHANGED", tool(reader, "get_opening_leads", input).path("code").asText());
        input.put("pair_id", pairs.getFirst().id());
        String withdraw = "withdraw_board_from_movement";
        assertEquals("ENTRY_CHANGED", tool(writer, withdraw, input).path("code").asText());
        input.put("expected_revision", revision);
        input.put("entry_id", UUID.randomUUID());
        assertEquals("ENTRY_CHANGED", tool(writer, withdraw, input).path("code").asText());
        input.put("entry_id", saved.path("entry_id").asText());
        assertTrue(tool(writer, withdraw, input).path("removedExistingResult").asBoolean());
        JsonNode cleared = tool(reader, "get_board_protocol", ref);
        assertTrue(cleared.path("rows").isArray() && cleared.path("rows").isEmpty(), cleared::toString);
        assertEquals(current, selected(director));
    }

    private static Map<String, Integer> templateSeat(int ns, int ew, int boardSet, int round, int table) {
        return Map.of("ns", ns, "ew", ew, "board_set_number", boardSet, "round_number", round, "table_number", table);
    }

    private Actor register() {
        long telegramId = NEXT_TELEGRAM.incrementAndGet();
        return new Actor(identities.register(identity(telegramId), new UserDto(null, null, "Иван", "Тестов", null)), telegramId);
    }

    private static ExternalIdentity identity(long telegramId) {
        return new ExternalIdentity(IdentityProvider.TELEGRAM, Long.toString(telegramId));
    }

    private String token(String subject, boolean writable) {
        return authorizations.issue(subject, writable ? McpSecurity.READ_WRITE_SCOPE : McpSecurity.READ_SCOPE, null);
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
