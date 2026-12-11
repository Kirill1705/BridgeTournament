package thor.bridge_tournament.mcp.write;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.methods.groupadministration.GetChat;
import org.telegram.telegrambots.meta.api.objects.chat.ChatFullInfo;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.domain.movement.MovementBodyNode;
import thor.bridge_tournament.core.domain.movement.MovementValidator;
import thor.bridge_tournament.core.mapping.MovementMapper;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.movement.MovementDto;
import thor.bridge_tournament.core.port.input.MovementService;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.core.port.input.UserService;
import thor.bridge_tournament.core.port.output.repository.UserRepository;
import thor.bridge_tournament.core.service.access.TournamentOperationsPlans.Preview;
import thor.bridge_tournament.mcp.McpApplication;
import thor.bridge_tournament.mcp.McpToolCatalog.Field;
import thor.bridge_tournament.mcp.McpToolCatalog.Parameters;
import thor.bridge_tournament.mcp.McpToolCatalog.ToolError;
import thor.bridge_tournament.presentation.telegram.TelegramAdminAccess;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static thor.bridge_tournament.mcp.McpToolCatalog.*;

@Component
@Profile(McpApplication.PROFILE)
public record McpAdministration(UserService users, UserIdentityService identities, UserRepository profiles,
                                MovementService movements, TelegramAdminAccess admin,
                                TelegramClient telegram, McpTelegramChanges approvals) implements McpMutationSource {
    private static final String TEMPLATE = "template";
    private static final String DESCRIPTION = "description";
    private static final String PAIRS_COUNT = "pairs_count";
    private static final String ROUNDS_COUNT = "rounds_count";
    private static final String MEETINGS = "meetings";
    private static final Field MEETING = object("meeting", true, required("ns", "integer"), required("ew", "integer"),
            required("board_set_number", "integer"), required("round_number", "integer"), required("table_number", "integer"));
    private static final Field TEMPLATE_FIELD = object(TEMPLATE, true,
            choice("type", true, "howell", "team_round_robin"), required(PAIRS_COUNT, "integer"),
            required(ROUNDS_COUNT, "integer"), optional(DESCRIPTION, "string"),
            new Field(MEETINGS, Map.of("type", "array", "minItems", 1, "items", MEETING.schema()), true));

    @Override
    public List<Action> actions() {
        return List.of(
                new Action("register_external_player", "Создать внешний профиль игрока с правами администратора.",
                        null, null, (actor, args, lock) -> {
                            requireAdmin(actor);
                            return new Preview(false, "Создать внешний профиль " + args.object("profile").text("surname") + ".",
                                    List.of(), null);
                        }, this::register, List.of(McpTournamentChanges.profileField("profile", true))),
                new Action("reserve_telegram_link", "Зарезервировать привязку Telegram к указанному профилю.",
                        null, null, (actor, args, lock) -> {
                            requireAdmin(actor);
                            UserDto target = profiles.getById(args.id("player_id"));
                            String username = args.text("username");
                            return new Preview(true, "Зарезервировать Telegram " + username + " для "
                                    + target.name() + " " + target.surname() + ".",
                                    List.of(target, identities.findLinkedAccount(IdentityProvider.TELEGRAM, username)), null);
                        }, (actor, args, detail) -> {
                            identities.linkByUsername(args.id("player_id"), IdentityProvider.TELEGRAM, args.text("username"));
                            return null;
                        }, List.of(uuid("player_id", true), required("username", "string"))),
                new Action("publish_movement_template", "Добавить движение в общий каталог с правами администратора.",
                        null, null, (actor, args, lock) -> {
                            requireAdmin(actor);
                            return templatePreview(args, true);
                        }, (actor, args, detail) -> saveTemplate(null, authorName(actor), args, (MovementDto) detail),
                        List.of(TEMPLATE_FIELD)),
                new Action("save_my_movement_template", "Добавить личный шаблон. Он доступен в турнирах, где вы судья.",
                        null, null, (actor, args, lock) -> templatePreview(args, false),
                        (actor, args, detail) -> saveTemplate(actor, null, args, (MovementDto) detail), List.of(TEMPLATE_FIELD)));
    }

    private void requireAdmin(UUID actor) {
        try {
            ChatFullInfo chat = telegram.execute(GetChat.builder().chatId(approvals.telegramId(actor)).build());
            if (chat != null && "private".equals(chat.getType()) && admin.isAdmin(chat.getUserName())) return;
        } catch (TelegramApiException ignored) {
            throw new ToolError("ADMIN_CHECK_UNAVAILABLE", "Не удалось проверить права администратора через Telegram.");
        }
        throw new ToolError("ADMIN_REQUIRED", "Операция доступна администратору бота.");
    }

    private Object register(UUID actor, Parameters args, Object detail) {
        Parameters profile = args.object("profile");
        UUID user = users.register(new UserDto(null, null, profile.text("first_name"), profile.text("surname"),
                McpTournamentChanges.category(profile)));
        return Map.of("user_id", user);
    }

    private String authorName(UUID actor) {
        UserDto profile = profiles.getById(actor);
        String name = profile.name() + " " + profile.surname();
        String label = name.replaceAll("[\\p{Cntrl}]+", " ").strip();
        return TournamentMessages.shorten(label, 100);
    }

    private Object saveTemplate(UUID author, String authorLabel, Parameters args, MovementDto movement) {
        movements.addMovementTemplate(author, authorLabel, args.object(TEMPLATE).text(DESCRIPTION, null), movement);
        return Map.of("saved", true);
    }

    private Preview templatePreview(Parameters args, boolean global) {
        Parameters template = args.object(TEMPLATE);
        int pairs = template.number(PAIRS_COUNT);
        int rounds = template.number(ROUNDS_COUNT);
        String type = template.text("type");
        if (!(template.value(MEETINGS) instanceof List<?> meetings) || meetings.isEmpty()) {
            throw new ToolError("INVALID_TEMPLATE", "Укажите встречи шаблона движения.");
        }
        List<MovementBodyNode> schedule = new ArrayList<>();
        for (Object value : meetings) {
            if (!(value instanceof Map<?, ?> item)) throw new ToolError("INVALID_TEMPLATE", "Укажите параметры каждой встречи.");
            Map<String, Object> values = new LinkedHashMap<>();
            item.forEach((key, field) -> values.put(key.toString(), field));
            Parameters row = new Parameters(values);
            schedule.add(new MovementBodyNode(row.number("ns"), row.number("ew"), row.number("board_set_number"),
                    row.number("round_number"), row.number("table_number")));
        }
        MovementDto movement = new MovementDto(type, rounds, pairs, schedule);
        MovementMapper.fromDto(movement);
        boolean repeats = new MovementValidator().repeatsOpponents(schedule);
        String summary = (global ? "Опубликовать общее движение " : "Сохранить личное движение ") + type + " для " + pairs
                + " пар и " + rounds + " туров. Встреч: " + schedule.size() + "."
                + (repeats ? " Некоторые пары встречаются повторно." : "");
        return new Preview(global || repeats, summary, List.of(movement), movement);
    }
}
