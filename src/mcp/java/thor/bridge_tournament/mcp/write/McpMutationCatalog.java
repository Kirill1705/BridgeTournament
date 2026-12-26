package thor.bridge_tournament.mcp.write;

import io.modelcontextprotocol.server.McpStatelessServerFeatures.SyncToolSpecification;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import thor.bridge_tournament.core.domain.settings.SettingKey;
import thor.bridge_tournament.core.port.input.UserSettingsService;
import thor.bridge_tournament.core.port.output.TransactionalManager;
import thor.bridge_tournament.core.service.access.TournamentOperationsAccess;
import thor.bridge_tournament.core.service.access.TournamentOperationsPlans.Preview;
import thor.bridge_tournament.mcp.McpApplication;
import thor.bridge_tournament.mcp.McpExtendedCatalog;
import thor.bridge_tournament.mcp.McpToolCatalog.Field;
import thor.bridge_tournament.mcp.McpToolCatalog.Parameters;
import thor.bridge_tournament.mcp.McpToolCatalog.ToolError;
import thor.bridge_tournament.mcp.write.McpMutationSource.Action;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static thor.bridge_tournament.mcp.McpToolCatalog.*;

@Component
@Profile(McpApplication.PROFILE)
public class McpMutationCatalog implements McpExtendedCatalog {
    private static final String TOKEN = "confirmation_token";
    private static final Field APPROVAL = uuid(TOKEN, true);
    private static final String OPERATION = "operation";
    private static final String RETRY_KEY = "idempotency_key";
    private final Map<String, Action> actions;
    private final TournamentOperationsAccess access;
    private final UserSettingsService settings;
    private final TransactionalManager transactions;
    private final McpChangeApprovals approvals;
    private final McpTelegramChanges telegram;
    private final McpIdempotency idempotency;

    public McpMutationCatalog(List<McpMutationSource> sources, TournamentOperationsAccess access, UserSettingsService settings,
                              TransactionalManager transactions, McpChangeApprovals approvals, McpTelegramChanges telegram,
                              McpIdempotency idempotency) {
        actions = sources.stream().flatMap(source -> source.actions().stream())
                .collect(Collectors.toMap(Action::name, action -> action, (first, second) -> {
                    throw new IllegalStateException("Duplicate MCP mutation " + first.name());
                }, LinkedHashMap::new));
        this.access = access;
        this.settings = settings;
        this.transactions = transactions;
        this.approvals = approvals;
        this.telegram = telegram;
        this.idempotency = idempotency;
    }

    @Override
    public List<SyncToolSpecification> tools() {
        return Stream.concat(Stream.of(
                        read("preview_change", "Показывает последствия операции, не меняя турнир.", this::preview,
                                required(OPERATION, "string"), required("arguments", "object")),
                        write("request_change_confirmation", "Отправляет предпросмотр пользователю в Telegram.", false,
                                (actor, args) -> requestConfirmation(actor, args.id(TOKEN)), APPROVAL),
                        read("get_change_confirmation", "Состояние подтверждения изменения и его предпросмотр.",
                                (actor, args) -> approvals.view(actor, args.id(TOKEN)), APPROVAL)),
                actions.values().stream().map(action -> write(action.name(), action.description(), true,
                        (actor, args) -> apply(actor, action, args),
                        Stream.concat(action.fields().stream(), Stream.of(uuid(TOKEN, false),
                                optional(RETRY_KEY, "string"))).toArray(Field[]::new)))).toList();
    }

    private Object preview(UUID actor, Parameters input) {
        Action action = actions.get(input.text(OPERATION));
        if (action == null) throw new ToolError("UNKNOWN_OPERATION", "Укажите имя поддерживаемой операции записи.");
        Map<String, Object> values = new LinkedHashMap<>(input.object("arguments").values());
        values.remove(TOKEN);
        values.remove(RETRY_KEY);
        Parameters args = new Parameters(values);
        args.validate(action.fields());
        Preview result = transactions.executeTransactional(() -> withTarget(actor, action, args,
                () -> plan(actor, action, args, false)));
        boolean confirmationRequired = result.confirmation() && confirmsChanges(actor);
        McpChangeApprovals.View confirmation = confirmationRequired
                ? approvals.create(actor, action.name(), args.values(), result.snapshot(), result.summary()) : null;
        return new PreviewResponse(result.summary(), confirmationRequired,
                confirmation == null ? null : confirmation.confirmation_token());
    }

    private Object apply(UUID actor, Action action, Parameters input) {
        UUID token = input.optionalId(TOKEN);
        Map<String, Object> values = new LinkedHashMap<>(input.values());
        values.remove(TOKEN);
        values.remove(RETRY_KEY);
        if (actor == null && token != null) throw new ToolError("INVALID_ARGUMENT", "Для регистрации подтверждение операции не требуется.");
        Parameters args = new Parameters(values, input.pendingProfile());
        Supplier<Object> transaction = () -> transactions.executeTransactional(() -> withTarget(actor, action, args, () -> {
            Preview plan = plan(actor, action, args, true);
            if (token == null && plan.confirmation() && confirmsChanges(actor)) {
                throw new ToolError("CONFIRMATION_REQUIRED", "Сначала выполните preview_change и подтвердите этот план в Telegram.");
            }
            if (token != null) approvals.verifySnapshot(actor, token, plan.snapshot());
            return action.writer().apply(actor, args, plan.detail());
        }));
        return idempotency.apply(actor, action.name(), input.text(RETRY_KEY, null), values,
                () -> token == null ? transaction.get() : approvals.apply(actor, token, action.name(), values, transaction));
    }

    private <T> T withTarget(UUID actor, Action action, Parameters args, Supplier<T> operation) {
        if (action.role() == null || action.role() == TournamentOperationsAccess.Role.PLAYER) return operation.get();
        return access.withDirectorTarget(actor, action.target().tournament(args), operation);
    }

    private McpChangeApprovals.View requestConfirmation(UUID actor, UUID token) {
        if (!confirmsChanges(actor)) {
            throw new ToolError("CONFIRMATIONS_DISABLED", "Подтверждения изменений MCP отключены в личных настройках Telegram.");
        }
        return telegram.request(actor, token);
    }

    private boolean confirmsChanges(UUID actor) {
        return Boolean.TRUE.equals(settings.getSetting(actor, SettingKey.CONFIRM_MCP_CHANGES.name()).value());
    }

    private Preview plan(UUID actor, Action action, Parameters args, boolean lock) {
        if (action.role() != null) {
            UUID tournamentId = action.target().tournament(args);
            if (tournamentId != null) {
                if (lock) access.lock(actor, tournamentId, action.role());
                else access.require(actor, tournamentId, action.role());
            }
        }
        return action.planner() == null ? new Preview(false, action.description(), List.of(), null)
                : action.planner().plan(actor, args, lock);
    }

    public record PreviewResponse(String summary, boolean confirmationRequired, UUID confirmation_token) {}
}
