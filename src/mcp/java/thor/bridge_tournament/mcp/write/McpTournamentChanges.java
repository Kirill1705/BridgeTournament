package thor.bridge_tournament.mcp.write;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import thor.bridge_tournament.core.domain.CurrentTournamentManager;
import thor.bridge_tournament.core.domain.settings.SettingKey;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.input.SettingsEditor;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.input.TournamentService.PlayerRemoval;
import thor.bridge_tournament.core.port.input.TournamentSettingsService;
import thor.bridge_tournament.core.port.input.TournamentTeamService;
import thor.bridge_tournament.core.port.input.UserService;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.core.port.input.UserSettingsService;
import thor.bridge_tournament.core.service.access.TournamentOperationsAccess.Role;
import thor.bridge_tournament.core.service.access.TournamentOperationsPlans;
import thor.bridge_tournament.core.service.access.TournamentOperationsPlans.Preview;
import thor.bridge_tournament.core.service.access.TournamentOperationsQueries;
import thor.bridge_tournament.mcp.McpApplication;
import thor.bridge_tournament.mcp.McpToolCatalog.Field;
import thor.bridge_tournament.mcp.McpToolCatalog.Parameters;
import thor.bridge_tournament.mcp.McpToolCatalog.ToolError;
import thor.bridge_tournament.mcp.auth.McpPendingProfile;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static thor.bridge_tournament.mcp.McpQueryTools.TOURNAMENT;
import static thor.bridge_tournament.mcp.McpQueryTools.TOURNAMENT_ID;
import static thor.bridge_tournament.mcp.McpToolCatalog.*;

@Component
@Profile(McpApplication.PROFILE)
public record McpTournamentChanges(TournamentService tournaments, TournamentSettingsService tournamentSettings,
                                   TournamentTeamService teamService, UserService users, UserIdentityService identities, UserSettingsService settings,
                                   CurrentTournamentManager current, TournamentOperationsPlans plans,
                                   TournamentOperationsQueries queries) implements McpMutationSource {
    private static final Field NAME = required("name", "string");
    private static final Field PLAYER = uuid("player_id", true);
    private static final Field PARTNER = uuid("partner_id", false);
    private static final String ACTIVE_PAIR_ID = "active_pair_id";
    private static final Field FIRST = uuid("first_pair_id", true);
    private static final Field SECOND = uuid("second_pair_id", true);
    private static final Field FIRST_NAME = required("first_name", "string");
    private static final Field SURNAME = required("surname", "string");
    private static final Field SPORT_CATEGORY = optional("sport_category", "number");

    @Override
    public List<Action> actions() {
        return List.of(
                action("save_my_profile", "Зарегистрироваться или обновить имя, фамилию и разряд своего профиля.", null, null, this::saveProfile,
                        FIRST_NAME, SURNAME, SPORT_CATEGORY),
                action("set_my_setting", "Изменить личную настройку результатов, уведомлений или выбора сдачи.", null, null,
                        (actor, args, detail) -> {
                            settings.setSetting(actor, args.text("key"), Boolean.toString(args.bool("value", false)));
                            return settings.getSetting(actor, args.text("key"));
                        }, choice("key", true, "request_result_confirmation", "notify_own_board_results",
                                "notify_tournament_status", "show_own_pair_points", "show_opening_leads", "ask_board_lookup_mode"), required("value", "boolean")),
                action("create_tournament", "Создать турнир и назначить себя судьёй.", null, null, this::createTournament,
                        NAME, choice("scoring", true, "IMP", "MP")),
                action("set_tournament_setting", "Изменить поддержку команд или процент отсечения ИМПов.", Role.DIRECTOR,
                        this::settingPreview, this::setSetting, TOURNAMENT_ID, choice("key", true, "teams_enabled", "imp_trim_percent"),
                        new Field("value", Map.of("type", List.of("boolean", "number")), true)),
                action("join_tournament", "Записаться в турнир или восстановить привязку существующего участника.", null, null, this::join,
                        TOURNAMENT_ID, object("partner", false, uuid("player_id", false), profileField("new_profile", false))),
                action("leave_tournament", "Выйти из турнира с сохранением сыгранных результатов.", Role.PLAYER,
                        (actor, args, lock) -> plans.participant(actor, args.id(TOURNAMENT), Role.PLAYER, actor, null, "leave_tournament"),
                        (actor, args, detail) -> Map.of("removed", tournaments.leaveTournament(actor)), TOURNAMENT_ID),
                action("detach_tournament_as_player", "Отвязаться от текущего турнира, сохранив участие и результаты.",
                        Role.PLAYER, null, (actor, args, detail) -> Map.of("detached", tournaments.detachPlayer(actor, args.id(TOURNAMENT))),
                        TOURNAMENT_ID),
                action("detach_tournament_as_director", "Отвязаться от текущего турнира, сохранив права судьи.",
                        Role.DIRECTOR, null, (actor, args, detail) -> Map.of("detached", tournaments.detachDirector(actor, args.id(TOURNAMENT))),
                        TOURNAMENT_ID),
                action("add_participant_as_director", "Записать игрока или пару. Для уже записанной пары восстанавливает выбор "
                                + "турнира в Telegram у обоих игроков. С active_pair_id разрешено только восстановление "
                                + "указанной пары в турнире со статусом STARTED.",
                        Role.DIRECTOR, this::participantPreview, this::addParticipant,
                        TOURNAMENT_ID, PLAYER, PARTNER, uuid(ACTIVE_PAIR_ID, false)),
                action("add_tournament_director", "Назначить судью без смены его привязки. По умолчанию предложить ему "
                                + "переключиться в Telegram. Для назначения без приглашения передайте invite=false.",
                        Role.DIRECTOR, this::directorPreview, this::addDirector, TOURNAMENT_ID, PLAYER, optional("invite", "boolean")),
                action("replace_tournament_player", "Заменить игрока, сохранив движение и результаты пары.", Role.DIRECTOR,
                        (actor, args, lock) -> plans.participant(actor, args.id(TOURNAMENT), Role.DIRECTOR,
                                args.id("player_id"), args.id("replacement_id"), "replace_tournament_player"),
                        (actor, args, detail) -> {
                            tournaments.changePlayer(actor, args.id("player_id"), args.id("replacement_id"));
                            return null;
                        }, TOURNAMENT_ID, PLAYER, uuid("replacement_id", true)),
                action("remove_tournament_participant", "Снять игрока или его пару судьёй.", Role.DIRECTOR,
                        (actor, args, lock) -> plans.participant(actor, args.id(TOURNAMENT), Role.DIRECTOR,
                                args.id("player_id"), null, "remove_tournament_participant"),
                        (actor, args, detail) -> Map.of("removed", tournaments.removePlayer(actor, (PlayerRemoval) detail)),
                        TOURNAMENT_ID, PLAYER),
                action("start_tournament", "Запустить турнир с текущим расписанием.", Role.DIRECTOR,
                        (actor, args, lock) -> plans.transition(actor, args.id(TOURNAMENT), "start"),
                        this::start, TOURNAMENT_ID),
                action("publish_preliminary_results", "Опубликовать предварительные результаты.", Role.DIRECTOR,
                        (actor, args, lock) -> plans.transition(actor, args.id(TOURNAMENT), "publish_preliminary"),
                        (actor, args, detail) -> {
                            tournaments.setPreliminaryResultsStatus(actor);
                            return null;
                        }, TOURNAMENT_ID),
                action("finish_tournament", "Завершить турнир и закрыть обычный ввод результатов.", Role.DIRECTOR,
                        (actor, args, lock) -> plans.transition(actor, args.id(TOURNAMENT), "finish"),
                        (actor, args, detail) -> {
                            tournaments.finishTournament(actor);
                            return null;
                        }, TOURNAMENT_ID),
                action("register_my_team", "Объединить свою пару со свободной парой.", Role.PLAYER, null, this::registerMine,
                        TOURNAMENT_ID, uuid("partner_pair_id", true), NAME),
                action("leave_my_team", "Покинуть и распустить свою команду.", Role.PLAYER,
                        (actor, args, lock) -> plans.dissolveTeam(actor, args.id(TOURNAMENT), Role.PLAYER, null),
                        (actor, args, detail) -> teamService.leave(actor), TOURNAMENT_ID),
                action("register_team_as_director", "Записать команду, при необходимости распустив прежние.", Role.DIRECTOR,
                        (actor, args, lock) -> plans.registerTeam(actor, args.id(TOURNAMENT),
                                args.id("first_pair_id"), args.id("second_pair_id"), args.text("name")), this::registerAsDirector,
                        TOURNAMENT_ID, FIRST, SECOND, NAME),
                action("dissolve_team_as_director", "Распустить команду судьёй.", Role.DIRECTOR,
                        (actor, args, lock) -> plans.dissolveTeam(actor, args.id(TOURNAMENT), Role.DIRECTOR, args.id("team_id")),
                        (actor, args, detail) -> teamService.dissolve(actor, args.id(TOURNAMENT), args.id("team_id")),
                        TOURNAMENT_ID, uuid("team_id", true)));
    }

    private static Action action(String name, String description, Role role, Planner planner, Writer writer, Field... fields) {
        return new Action(name, description, role, args -> args.optionalId(TOURNAMENT), planner, writer, List.of(fields));
    }

    public static Field profileField(String name, boolean required) {
        return object(name, required, FIRST_NAME, SURNAME, SPORT_CATEGORY);
    }

    private Object saveProfile(UUID actor, Parameters args, Object detail) {
        if (actor == null) {
            McpPendingProfile pending = args.pendingProfile();
            return Map.of("user_id", identities.register(pending.identity(), new UserDto(null, pending.username(),
                    args.text("first_name"), args.text("surname"), category(args))));
        }
        UserDto previous = current.getUserRepository().getById(actor);
        UserDto profile = new UserDto(actor, previous.username(), args.text("first_name"), args.text("surname"),
                category(args), previous.externallyAvailable(), previous.scopeTournamentId());
        return Map.of("user_id", users.register(profile));
    }

    private Object createTournament(UUID actor, Parameters args, Object detail) {
        tournaments.createTournament(actor, args.text("scoring"), args.text("name"));
        return tournaments.getCurrentTournaments(actor).directorTournament().tournament();
    }

    private Preview settingPreview(UUID actor, Parameters args, boolean lock) {
        UUID id = args.id(TOURNAMENT);
        TournamentOperationsQueries.TournamentContext context = queries.context(actor, id);
        String key = args.text("key");
        Object value = context.settings().get(key);
        return new Preview(context.tournament().status() == TournamentStatus.PRELIMINARY_RESULTS
                || context.tournament().status() == TournamentStatus.FINISHED,
                "В турнире «" + context.tournament().name() + "» изменить " + key + " с " + value + " на " + args.value("value") + ".",
                List.of(id, context.tournament().status(), value), value);
    }

    private Object setSetting(UUID actor, Parameters args, Object detail) {
        SettingKey key = "teams_enabled".equals(args.text("key")) ? SettingKey.TEAMS_ENABLED : SettingKey.IMP_TRIM_FRACTION;
        SettingsEditor editor = tournamentSettings.editSettings(actor);
        editor.setSetting(key.name(), args.value("value").toString());
        return editor.getSetting(key.name());
    }

    private Object join(UUID actor, Parameters args, Object detail) {
        UUID id = args.id(TOURNAMENT);
        if (current.getTournamentRepository().getAllPlayerIds(id).contains(actor)) {
            if (tournaments.restorePlayerBinding(id, actor) || args.value("partner") == null
                    || queries.playerPair(actor, id).isPresent()) return queries.myContext(actor);
        }
        if (args.value("partner") == null) {
            tournaments.joinTournament(id, actor, null);
            return queries.myContext(actor);
        }
        Parameters partner = args.object("partner");
        if (partner.values().size() != 1) throw new ToolError("INVALID_PARTNER", "Выберите player_id или new_profile.");
        if (partner.value("player_id") != null) {
            tournaments.joinTournament(id, actor, partner.id("player_id"));
            return queries.myContext(actor);
        }
        Parameters profile = partner.object("new_profile");
        UUID created = tournaments.registerPartnerAndJoin(id, actor, new UserDto(null, null,
                profile.text("first_name"), profile.text("surname"), category(profile)));
        return Map.of("partner_id", created, "context", queries.myContext(actor));
    }

    private Preview directorPreview(UUID actor, Parameters args, boolean lock) {
        Preview preview = plans.participant(actor, args.id(TOURNAMENT), Role.DIRECTOR,
                args.id("player_id"), null, "add_tournament_director");
        if (!args.bool("invite", true)) return preview;
        return new Preview(preview.confirmation(), preview.summary() + " Предложить сменить турнир в Telegram.",
                preview.snapshot(), preview.detail());
    }

    private Object addDirector(UUID actor, Parameters args, Object detail) {
        UUID director = args.id("player_id");
        boolean invite = args.bool("invite", true);
        if (invite) tournaments.inviteTournamentDirector(actor, director, args.id(TOURNAMENT));
        else tournaments.addTournamentDirector(actor, director);
        return Map.of("completed", true, "invitation_requested", invite);
    }

    private Preview participantPreview(UUID actor, Parameters args, boolean lock) {
        UUID expected = args.optionalId(ACTIVE_PAIR_ID);
        UUID partner = args.optionalId("partner_id");
        UUID player = args.id("player_id");
        if (expected != null && current.getByTd(actor).getStatus() != TournamentStatus.STARTED) {
            throw new ToolError("TOURNAMENT_NOT_STARTED", "Турнир не в стадии игры. Привязки сохранены.");
        }
        if (partner != null) {
            for (PairDto pair : tournaments.getAllPlayers(actor).pairs()) {
                if (!pair.matches(player, partner)) continue;
                if (expected != null && !expected.equals(pair.id())) break;
                return new Preview(false, "Восстановить привязки игроков пары " + TournamentOperationsPlans.pairName(pair)
                        + " в Telegram. Состав и результаты сохранятся.", List.of(pair.id()), null);
            }
        }
        if (expected != null) throw new ToolError("PAIR_CHANGED", "Пара отсутствует или её состав изменился.");
        return new Preview(false, "Записать участника или пару в турнир.", List.of(), null);
    }

    private Object addParticipant(UUID actor, Parameters args, Object detail) {
        UUID partner = args.optionalId("partner_id");
        if (partner == null) {
            tournaments.addPlayer(actor, args.id("player_id"));
            return null;
        }
        TournamentService.PairRegistrationResult result = tournaments.addPair(actor, args.id("player_id"), partner);
        return Map.of("pair_id", result.pairId(), "already_registered", result.alreadyRegistered(),
                "restored_bindings", result.restoredBindings());
    }

    private Object start(UUID actor, Parameters args, Object detail) {
        UUID id = args.id(TOURNAMENT);
        tournaments.startTournament(actor, id);
        return queries.context(actor, id);
    }

    private Object registerMine(UUID actor, Parameters args, Object detail) {
        UUID id = args.id(TOURNAMENT);
        PairDto own = queries.playerPair(actor, id).orElseThrow(() -> new ToolError("PAIR_REQUIRED", "Сначала запишитесь в пару."));
        teamService.register(actor, TournamentTeamService.Role.PLAYER, id, own.id(),
                args.id("partner_pair_id"), args.text("name"), Set.of());
        return queries.myContext(actor).team();
    }

    private Object registerAsDirector(UUID actor, Parameters args, Object detail) {
        UUID id = args.id(TOURNAMENT);
        Set<UUID> confirmed = ((Set<?>) detail).stream().map(UUID.class::cast).collect(java.util.stream.Collectors.toUnmodifiableSet());
        List<thor.bridge_tournament.core.port.dto.tournament.TournamentTeamDto> conflicts = teamService.register(actor,
                TournamentTeamService.Role.DIRECTOR, id, args.id("first_pair_id"), args.id("second_pair_id"), args.text("name"), confirmed);
        if (!conflicts.isEmpty()) throw new ToolError("PREVIEW_STALE", "Состав прежних команд изменился. Обновите предпросмотр.");
        return queries.teams(actor, id);
    }

    public static Double category(Parameters args) {
        return args.value("sport_category") instanceof Number number ? number.doubleValue() : null;
    }
}
