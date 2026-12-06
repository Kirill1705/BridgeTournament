package thor.bridge_tournament.mcp.write;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.methods.groupadministration.GetChat;
import org.telegram.telegrambots.meta.api.objects.chat.ChatFullInfo;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.domain.movement.MovementBodyNode;
import thor.bridge_tournament.core.domain.tournament.MovementType;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.movement.MovementDto;
import thor.bridge_tournament.core.port.input.MovementService;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.core.port.input.UserService;
import thor.bridge_tournament.core.port.output.repository.MovementRepository;
import thor.bridge_tournament.core.port.output.repository.UserRepository;
import thor.bridge_tournament.core.service.access.TournamentOperationsPlans.Preview;
import thor.bridge_tournament.mcp.McpApplication;
import thor.bridge_tournament.mcp.McpToolCatalog.Parameters;
import thor.bridge_tournament.mcp.McpToolCatalog.ToolError;
import thor.bridge_tournament.presentation.telegram.TelegramAdminAccess;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static thor.bridge_tournament.mcp.McpToolCatalog.*;

@Component
@Profile(McpApplication.PROFILE)
public record McpAdministration(UserService users, UserIdentityService identities, UserRepository profiles,
                                MovementService movements, MovementRepository templates, TelegramAdminAccess admin,
                                TelegramClient telegram, McpTelegramChanges approvals) implements McpMutationSource {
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
                new Action("publish_movement_template", "Опубликовать глобальный шаблон движения для будущих турниров.",
                        null, null, this::templatePreview, (actor, args, detail) -> {
                            movements.addMovement((MovementDto) detail);
                            return null;
                        }, List.of(required("template", "object"))));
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

    private Preview templatePreview(UUID actor, Parameters args, boolean lock) {
        requireAdmin(actor);
        Parameters template = args.object("template");
        int pairs = template.number("pairs_count");
        int rounds = template.number("rounds_count");
        String type = MovementType.valueOf(template.text("type").toUpperCase(Locale.ROOT)).name().toLowerCase(Locale.ROOT);
        if (!(template.value("meetings") instanceof List<?> meetings) || meetings.isEmpty()) {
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
        if (lock) templates.lockTemplate(pairs, rounds, type);
        Optional<UUID> existing = templates.find(pairs, rounds, type);
        return new Preview(true, "Опубликовать глобальное движение " + type + " для " + pairs + " пар и " + rounds
                + " туров. Встреч: " + schedule.size() + "." + (existing.isPresent() ? " Прежний шаблон будет заменён." : ""),
                List.of(existing), movement);
    }
}
