package thor.bridge_tournament.mcp;

import io.modelcontextprotocol.server.McpStatelessServerFeatures.SyncToolSpecification;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.domain.tournament.Tournament;
import thor.bridge_tournament.core.exception.BoardAnalysisException;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.board.OpeningLeadsDto;
import thor.bridge_tournament.core.port.dto.movement.MovementTemplateDto;
import thor.bridge_tournament.core.port.output.BoardAnalysisCalculator;
import thor.bridge_tournament.core.port.output.ConfirmationSender;
import thor.bridge_tournament.core.port.output.repository.CurrentTournamentRepository;
import thor.bridge_tournament.core.port.output.repository.ExternalAccountRepository;
import thor.bridge_tournament.core.service.access.TournamentOperationsAccess;
import thor.bridge_tournament.core.service.access.TournamentOperationsAccess.Role;
import thor.bridge_tournament.core.service.access.TournamentOperationsPlans.Preview;
import thor.bridge_tournament.core.service.access.TournamentOperationsQueries;
import thor.bridge_tournament.infrastructure.repository.DirectorCatalog;
import thor.bridge_tournament.mcp.write.McpMutationSource;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeoutException;

import static thor.bridge_tournament.mcp.McpQueryTools.*;
import static thor.bridge_tournament.mcp.McpToolCatalog.*;

@Component
@Profile(McpApplication.PROFILE)
public record McpDirectorTools(DirectorCatalog catalog, TournamentOperationsAccess access, TournamentOperationsQueries queries,
                               CurrentTournamentRepository bindings,
                               ExternalAccountRepository accounts, ConfirmationSender invitations,
                               BoardAnalysisCalculator analysis) implements McpExtendedCatalog, McpMutationSource {
    private static final String DIRECTOR = "director_id";
    private static final String PAIRS = "pairs_count";
    private static final String ROUNDS = "rounds_count";
    private static final String TEAM = "team";
    private static final String REVISION = "expected_revision";

    @Override
    public List<SyncToolSpecification> tools() {
        return List.of(
                read("list_director_tournaments", "Все мои судейские турниры, сначала новые. Поиск по названию или фамилии судьи. "
                                + "Для просмотра и редактирования передавайте tournament_id, переключение Telegram не требуется.",
                        this::tournaments, optional("query", "string"), LIMIT, CURSOR),
                read("search_movement_templates", "Искать общие и собственные шаблоны без выбора турнира. Фильтры можно сочетать.",
                        this::templates, optional(PAIRS, "integer"), optional(ROUNDS, "integer"), optional(TEAM, "boolean"), LIMIT, CURSOR),
                read("get_movement_template", "Встречи общего или собственного шаблона из search_movement_templates. Столы нумеруются с нуля.",
                        this::template, uuid("template_id", true)),
                read("get_opening_leads", "Для судьи. Атаки по утверждённому результату из get_board_protocol. "
                                + "Для каждой карты указано отклонение от контракта при игре на открытых картах. Меньше выгоднее защите.",
                        this::leads, TOURNAMENT_ID, BOARD_NUMBER, uuid("entry_id", true), required(REVISION, "integer")));
    }

    private Object tournaments(UUID actor, Parameters args) {
        UUID selected = bindings.getTournamentIdByTd(actor).orElse(null);
        String query = normalized(args.text("query", ""));
        return page(catalog.tournaments(actor).stream()
                .filter(row -> query.isEmpty() || normalized(row.name()).contains(query)
                        || row.directors().stream().anyMatch(person -> normalized(person.surname()).contains(query)))
                .map(row -> new DirectorTournament(row.id(), row.name(), row.createdAt().toString(), row.status(),
                        row.countType(), row.directors(), row.id().equals(selected))).toList(), args);
    }

    private static String normalized(String text) {
        return text == null ? "" : text.strip().toLowerCase(Locale.ROOT).replace('ё', 'е');
    }

    private Object templates(UUID actor, Parameters args) {
        Integer pairs = positiveFilter(args, PAIRS);
        Integer rounds = positiveFilter(args, ROUNDS);
        Boolean team = args.value(TEAM) == null ? null : args.bool(TEAM, false);
        return page(catalog.templates(actor, pairs, rounds, team).stream()
                .map(row -> new Template(row.id(), row.type(), row.pairsCount(), row.roundsCount(), row.description(),
                        row.authorLabel(), row.personal())).toList(), args);
    }

    private Object template(UUID actor, Parameters args) {
        MovementTemplateDto template = catalog.template(actor, args.id("template_id"));
        List<Seat> meetings = template.movement().body().stream()
                .map(row -> new Seat(row.ns(), row.ew(), row.boardSetNumber(), row.roundNumber(), row.tableNumber())).toList();
        return new TemplateDetails(template.movement().type(), template.movement().pairsCount(),
                template.movement().roundsCount(), template.description(), meetings);
    }

    private static Integer positiveFilter(Parameters args, String key) {
        if (args.value(key) == null) return null;
        int value = args.number(key);
        if (value < 1) throw new ToolError("INVALID_ARGUMENT", "Укажите положительное число в " + key + ".");
        return value;
    }

    private Object leads(UUID actor, Parameters args) {
        UUID id = args.id(TOURNAMENT);
        BoardEntryDto entry = access.asDirector(actor, id, false,
                () -> queries.approvedEntry(actor, id, args.number(BOARD), args.id("entry_id")));
        if (entry.revision() != args.number(REVISION)) {
            throw new ToolError("ENTRY_CHANGED", "Результат изменился. Перечитайте протокол сдачи.");
        }
        if (!OpeningLeadsDto.applicable(entry)) {
            throw new ToolError("LEADS_UNAVAILABLE", "Нужны контракт, разыгрывающий и все четыре руки.");
        }
        try {
            OpeningLeadsDto leads = analysis.openingLeads(entry).join();
            return new Leads(entry.id(), entry.revision(), leads.contract(), leads.declarer(), leads.leader(),
                    entry.lead(), leads.results());
        } catch (CompletionException failure) {
            if (failure.getCause() instanceof TimeoutException) {
                throw new ToolError("ANALYSIS_TIMEOUT", "Не удалось рассчитать атаки за 5 секунд.");
            }
            if (failure.getCause() instanceof BoardAnalysisException error) {
                throw new ToolError("LEADS_UNAVAILABLE", error.getMessage());
            }
            throw new ToolError("LEADS_UNAVAILABLE", "Не удалось рассчитать атаки. Попробуйте позже.");
        }
    }

    @Override
    public List<Action> actions() {
        return List.of(new Action("switch_director_tournament", "Выбрать свой судейский турнир в Telegram. "
                + "Снимает привязку к другому турниру, сохраняя участие. С director_id другого действующего судьи "
                + "только предлагает ему переключиться в Telegram.", Role.DIRECTOR, args -> args.id(TOURNAMENT),
                this::switchPreview, this::switchDirector, List.of(TOURNAMENT_ID, uuid(DIRECTOR, false))));
    }

    private Preview switchPreview(UUID actor, Parameters args, boolean lock) {
        Tournament tournament = access.require(actor, args.id(TOURNAMENT), Role.DIRECTOR);
        UUID director = args.optionalId(DIRECTOR);
        if (director == null || actor.equals(director)) {
            return new Preview(false, "Выбрать в Telegram турнир «" + tournament.getName()
                    + "». Привязка к другому турниру будет снята.", List.of(tournament.getUuid()), null);
        }
        if (!tournament.getTds().contains(director)) {
            throw new ToolError("DIRECTOR_REQUIRED", "Пригласить можно только судью этого турнира.");
        }
        tournament.checkParticipantsCanBeChanged();
        if (!accounts.hasAccount(director, IdentityProvider.TELEGRAM)) {
            throw new ToolError("TELEGRAM_UNAVAILABLE", "У судьи нет привязанного Telegram.");
        }
        return new Preview(true, "Предложить судье " + director + " выбрать в Telegram турнир «" + tournament.getName() + "».",
                List.of(tournament.getUuid(), director),
                new ConfirmationSender.DirectorInvitation(tournament.getUuid(), tournament.getName(), director));
    }

    private Object switchDirector(UUID actor, Parameters args, Object detail) {
        UUID id = args.id(TOURNAMENT);
        if (detail instanceof ConfirmationSender.DirectorInvitation invitation) {
            if (bindings.getTournamentIdByTd(invitation.directorId()).filter(id::equals).isPresent()) {
                return Map.of(TOURNAMENT, id, DIRECTOR, invitation.directorId(), "outcome", "already_selected");
            }
            invitations.inviteDirector(invitation);
            return Map.of(TOURNAMENT, id, DIRECTOR, invitation.directorId(), "outcome", "invitation_requested");
        }
        bindings.switchTd(id, actor);
        return Map.of(TOURNAMENT, id, DIRECTOR, actor, "outcome", "selected");
    }

    public record DirectorTournament(UUID tournament_id, String name, String created_at, String status, String scoring,
                                     List<DirectorCatalog.Name> directors, boolean selected) {}
    public record Template(UUID template_id, String type, int pairs_count, int rounds_count, String description,
                           String author_label, boolean personal) {}
    public record Seat(int ns, int ew, int board_set_number, int round_number, int table_number) {}
    public record TemplateDetails(String type, int pairs_count, int rounds_count, String description, List<Seat> meetings) {}
    public record Leads(UUID entry_id, int revision, String contract, String declarer, String leader, String played_lead,
                        Map<String, Integer> results) {}
}
