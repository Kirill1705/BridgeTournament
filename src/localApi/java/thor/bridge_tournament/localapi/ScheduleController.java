package thor.bridge_tournament.localapi;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import thor.bridge_tournament.core.domain.movement.ScheduledBoard;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.exception.ResourceNotFoundException;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.input.TournamentScheduleService;
import thor.bridge_tournament.core.port.input.TournamentScheduleService.AxisChange;
import thor.bridge_tournament.core.port.input.TournamentScheduleService.Edit;
import thor.bridge_tournament.core.port.input.TournamentScheduleService.MeetingSelection;
import thor.bridge_tournament.core.port.input.TournamentScheduleService.PairSwap;
import thor.bridge_tournament.core.port.input.TournamentScheduleService.Schedule;
import thor.bridge_tournament.core.port.input.TournamentScheduleService.ScheduledMeeting;
import thor.bridge_tournament.core.port.input.TournamentScheduleService.TemplateOption;
import thor.bridge_tournament.localapi.security.ActorId;

import java.util.List;
import java.util.UUID;

import static thor.bridge_tournament.localapi.ApiPaths.CURRENT_TOURNAMENT;
import static thor.bridge_tournament.localapi.ApiPaths.DIRECTOR;
import static thor.bridge_tournament.localapi.ApiPaths.MEETINGS;

@RestController
@RequestMapping(CURRENT_TOURNAMENT)
public class ScheduleController {
    private static final String SCHEDULE = DIRECTOR + "/schedule";
    private final TournamentScheduleService schedules;

    public ScheduleController(TournamentScheduleService schedules) {
        this.schedules = schedules;
    }

    @GetMapping(MEETINGS + "/pairs")
    public MeetingSelection selection(@ActorId UUID actor, @RequestParam(required = false) UUID tournamentId) {
        return schedules.meetingSelection(actor, tournamentId);
    }

    @GetMapping(MEETINGS)
    public List<ScheduledMeeting> meetings(@ActorId UUID actor, @RequestParam UUID tournamentId,
                                           @RequestParam UUID nsPairId, @RequestParam UUID ewPairId) {
        if (nsPairId.equals(ewPairId)) throw new DomainValidationException("Выберите две разные пары.");
        List<PairDto> pairs = schedules.meetingSelection(actor, tournamentId).pairs();
        return schedules.findMeetings(actor, tournamentId, findPair(pairs, nsPairId), findPair(pairs, ewPairId));
    }

    private static PairDto findPair(List<PairDto> pairs, UUID id) {
        return pairs.stream().filter(pair -> id.equals(pair.id())).findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Пара не найдена в этом турнире."));
    }

    @GetMapping(SCHEDULE)
    public Schedule schedule(@ActorId UUID actor) {
        return schedules.schedule(actor);
    }

    @GetMapping(SCHEDULE + "/templates")
    public List<TemplateOption> templates(@ActorId UUID actor, @RequestParam UUID tournamentId,
                                          @RequestParam @Positive int boardCount) {
        return schedules.templates(actor, tournamentId, boardCount);
    }

    @PostMapping(SCHEDULE + "/template")
    public ResponseEntity<Preview> template(@ActorId UUID actor, @Valid @RequestBody Template input) {
        Edit edit = schedules.planTemplate(actor, input.tournamentId(), input.boardCount(), input.templateId());
        return apply(actor, edit, input.clearAll(), input.confirmation());
    }

    @PostMapping(SCHEDULE + MEETINGS)
    public ResponseEntity<Preview> addMeeting(@ActorId UUID actor, @Valid @RequestBody Meeting input) {
        Edit edit = schedules.planMeeting(actor, input.tournamentId(), input.boardNumber(), input.nsPairId(),
                input.ewPairId(), input.tableNumber(), input.roundNumber());
        return apply(actor, edit, input.clearAll(), input.confirmation());
    }

    @PostMapping(SCHEDULE + MEETINGS + "/removal")
    public ResponseEntity<Preview> removeMeeting(@ActorId UUID actor, @Valid @RequestBody Removal input) {
        Edit edit = schedules.removeMeeting(actor, input.tournamentId(), input.boardNumber(), input.nsPairId(), input.ewPairId());
        return apply(actor, edit, false, input.confirmation());
    }

    @PostMapping(SCHEDULE + "/clear")
    public ResponseEntity<Preview> clear(@ActorId UUID actor, @Valid @RequestBody Clear input) {
        return apply(actor, schedules.removeSchedule(actor, input.tournamentId()), false, input.confirmation());
    }

    private ResponseEntity<Preview> apply(UUID actor, Edit edit, Boolean clearAll, Preview confirmation) {
        boolean removeAll = Boolean.TRUE.equals(clearAll) && (!edit.conflicts().isEmpty() || edit.skipped() > 0);
        List<ScheduledBoard> removals = removeAll ? edit.allRemovals() : edit.conflicts();
        Preview preview = new Preview(edit, removeAll, removals.stream().filter(ScheduledBoard::draft).count());
        if (confirmation == null) return ResponseEntity.ok(preview);
        // Only pass the recomputed plan to the service. It rechecks the schedule under lock.
        ApiErrors.requireConfirmation("schedule-changed", "План изменился. Проверьте новые назначения и удаления.", preview, confirmation);
        schedules.apply(actor, edit, removeAll);
        return ResponseEntity.noContent().build();
    }

    @PostMapping(SCHEDULE + "/swap-pairs")
    public ResponseEntity<PairSwap> swapPairs(@ActorId UUID actor, @Valid @RequestBody SwapPairs input) {
        PairSwap change = schedules.planPairSwap(actor, input.tournamentId(), input.firstPairId(), input.secondPairId());
        if (input.confirmation() == null) return ResponseEntity.ok(change);
        ApiErrors.requireConfirmation("schedule-changed", "Расписание изменилось. Проверьте обмен заново.", change, input.confirmation());
        schedules.swapPairs(actor, change);
        return ResponseEntity.noContent().build();
    }

    @PostMapping(SCHEDULE + "/swap-axes")
    public ResponseEntity<AxisChange> swapAxes(@ActorId UUID actor, @Valid @RequestBody Swap input) {
        AxisChange change = schedules.findAxes(actor, input.tournamentId(), input.boardNumber(), input.firstPairId(), input.secondPairId());
        if (change.planned() == null && change.recorded() == null) {
            throw new ResourceNotFoundException("Нет назначения или утверждённого результата для этой встречи.");
        }
        if (input.confirmation() == null) return ResponseEntity.ok(change);
        ApiErrors.requireConfirmation("axes-changed", "Проверьте назначение и результат заново.", change, input.confirmation());
        schedules.swapAxes(actor, change);
        return ResponseEntity.noContent().build();
    }

    public record Preview(Edit edit, boolean clearAll, long removedDrafts) {}

    public record Template(@NotNull UUID tournamentId, @Positive @NotNull Integer boardCount, @NotNull UUID templateId,
                           Boolean clearAll, Preview confirmation) {}

    public record Meeting(@NotNull UUID tournamentId, @Positive @NotNull Integer boardNumber,
                          @NotNull UUID nsPairId, @NotNull UUID ewPairId, @Positive @NotNull Integer tableNumber,
                          @Positive Integer roundNumber, Boolean clearAll, Preview confirmation) {}

    public record Removal(@NotNull UUID tournamentId, @Positive @NotNull Integer boardNumber,
                          @NotNull UUID nsPairId, @NotNull UUID ewPairId, Preview confirmation) {}

    public record Clear(@NotNull UUID tournamentId, Preview confirmation) {}

    public record SwapPairs(@NotNull UUID tournamentId, @NotNull UUID firstPairId, @NotNull UUID secondPairId,
                            PairSwap confirmation) {}

    public record Swap(@NotNull UUID tournamentId, @Positive @NotNull Integer boardNumber,
                       @NotNull UUID firstPairId, @NotNull UUID secondPairId, AxisChange confirmation) {}
}
