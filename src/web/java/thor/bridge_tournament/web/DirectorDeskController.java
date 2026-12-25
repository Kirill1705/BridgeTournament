package thor.bridge_tournament.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import thor.bridge_tournament.core.domain.CurrentTournamentManager;
import thor.bridge_tournament.core.domain.tournament.CountType;
import thor.bridge_tournament.core.exception.BoardAnalysisException;
import thor.bridge_tournament.core.exception.DomainConflictException;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.mapping.TournamentMapper;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.board.OpeningLeadsDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentPlayers;
import thor.bridge_tournament.core.port.input.BoardService;
import thor.bridge_tournament.core.port.input.TournamentResultService;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.input.TournamentTeamService;
import thor.bridge_tournament.core.port.input.TournamentSettingsService;
import thor.bridge_tournament.core.port.output.BoardAnalysisCalculator;
import thor.bridge_tournament.core.service.access.TournamentOperationsQueries;
import thor.bridge_tournament.core.service.access.TournamentOperationsQueries.BoardStatus;
import thor.bridge_tournament.localapi.ApiModels;
import thor.bridge_tournament.localapi.MinimaxJobs;
import thor.bridge_tournament.localapi.security.ActorId;
import thor.bridge_tournament.presentation.html.HtmlProtocolCreator;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeoutException;

@RestController
@RequestMapping("/api/director/desk")
public class DirectorDeskController {
    private final CurrentTournamentManager current;
    private final TournamentService tournaments;
    private final TournamentOperationsQueries queries;
    private final TournamentResultService results;
    private final TournamentTeamService teams;
    private final TournamentSettingsService settings;
    private final BoardService boards;
    private final MinimaxJobs jobs;
    private final HtmlProtocolCreator protocols;
    private final DirectorProfiles profiles;
    private final BoardAnalysisCalculator analysis;

    public DirectorDeskController(CurrentTournamentManager current, TournamentService tournaments,
                                  TournamentOperationsQueries queries,
                                  TournamentResultService results, TournamentTeamService teams, BoardService boards,
                                  MinimaxJobs jobs, HtmlProtocolCreator protocols,
                                  TournamentSettingsService settings, DirectorProfiles profiles, BoardAnalysisCalculator analysis) {
        this.current = current;
        this.tournaments = tournaments;
        this.queries = queries;
        this.results = results;
        this.teams = teams;
        this.settings = settings;
        this.boards = boards;
        this.jobs = jobs;
        this.protocols = protocols;
        this.profiles = profiles;
        this.analysis = analysis;
    }

    @GetMapping("/profiles")
    public DirectorProfiles.Matches profiles(@ActorId UUID actor, @RequestHeader(DirectorAccess.HEADER) UUID id,
                                              @RequestParam String prefix) {
        return profiles.search(actor, id, prefix);
    }

    @GetMapping
    public Desk desk(@ActorId UUID actor, @RequestHeader(DirectorAccess.HEADER) UUID id) {
        return new Desk(TournamentMapper.toDto(current.getSelected(actor, id, false)), tournaments.getAllPlayers(actor),
                queries.directors(actor, id), queries.boardStatuses(actor, id),
                settings.readSettings(actor, id).stream().map(ApiModels.Setting::from).toList());
    }

    @PostMapping("/boards")
    public ApiModels.CreatedId<Integer> add(@ActorId UUID actor, @Valid @RequestBody NewBoard input) {
        int board = input.pbn() == null || input.pbn().isBlank()
                ? boards.addBoard(input.number()) : boards.addBoard(input.number(), input.pbn());
        tournaments.addBoardToTournament(board, actor);
        return new ApiModels.CreatedId<>(board);
    }

    @GetMapping("/minimax/{jobId}")
    public MinimaxJobs.Status job(@ActorId UUID actor, @PathVariable UUID jobId) {
        return jobs.get(actor, jobId);
    }

    @PostMapping("/boards/{boardNumber}/entries/{entryId}/opening-leads")
    public OpeningLeadsDto openingLeads(@ActorId UUID actor, @RequestHeader(DirectorAccess.HEADER) UUID id,
                                        @PathVariable @Positive int boardNumber, @PathVariable UUID entryId,
                                        @RequestBody @Valid LeadRequest request) {
        BoardEntryDto entry = queries.approvedEntry(actor, id, boardNumber, entryId);
        if (!OpeningLeadsDto.applicable(entry)) {
            throw new DomainValidationException("Для анализа атак нужны контракт, разыгрывающий и все четыре руки.");
        }
        if (entry.revision() != request.revision() || !entry.board().deal().hands().equals(request.hands())) {
            throw new DomainConflictException("Расклад или результат изменился. Откройте протокол заново.");
        }
        try {
            return analysis.openingLeads(entry).join();
        } catch (CompletionException failure) {
            if (failure.getCause() instanceof BoardAnalysisException error) throw error;
            throw new BoardAnalysisException(failure.getCause() instanceof TimeoutException
                    ? "Не удалось рассчитать атаки за 5 секунд. Попробуйте ещё раз."
                    : "Сейчас не удалось рассчитать атаки. Попробуйте позже.");
        }
    }

    @GetMapping("/report.html")
    public ResponseEntity<byte[]> report(@ActorId UUID actor, @RequestHeader(DirectorAccess.HEADER) UUID id,
                                          @RequestParam Optional<CountType> scoring,
                                          @RequestParam(defaultValue = "false") boolean team) throws IOException {
        File file = team ? protocols.create(teams.getReportIfTeamsEnabled(actor, id, scoring))
                : protocols.create(results.getReport(actor, id, scoring));
        try {
            return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION,
                            "attachment; filename=" + (team ? "teams" : "results") + ".html")
                    .header(HttpHeaders.CONTENT_TYPE, "text/html;charset=UTF-8").body(Files.readAllBytes(file.toPath()));
        } finally {
            Files.deleteIfExists(file.toPath());
        }
    }

    public record NewBoard(@Positive int number, String pbn) {}
    public record LeadRequest(@NotNull Integer revision, @NotNull Map<String, String> hands) {}
    public record Desk(TournamentDto tournament, TournamentPlayers roster, List<UserDto> directors, List<BoardStatus> boards,
                       List<ApiModels.Setting> settings) {}
}
