package thor.bridge_tournament.localapi;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import thor.bridge_tournament.core.port.dto.board.BoardEntryConfirmationOutcome;
import thor.bridge_tournament.core.port.dto.board.BoardEntryEditDto;
import thor.bridge_tournament.core.port.input.BoardEntryConfirmationService;
import thor.bridge_tournament.core.port.input.BoardEntryEditService;
import thor.bridge_tournament.localapi.ApiModels.EntryInput;
import thor.bridge_tournament.localapi.ApiModels.EntryResult;
import thor.bridge_tournament.localapi.security.ActorId;

import java.util.UUID;

import static thor.bridge_tournament.localapi.ApiPaths.*;

@RestController
@RequestMapping(ROOT + ENTRIES)
public class EntryController {
    private static final String ENTRY_ID = "/{entryId}";
    private static final String LAST = "/last";
    private final BoardEntryEditService edits;
    private final BoardEntryConfirmationService confirmations;

    public EntryController(BoardEntryEditService edits, BoardEntryConfirmationService confirmations) {
        this.edits = edits;
        this.confirmations = confirmations;
    }

    @GetMapping(LAST)
    public BoardEntryEditDto last(@ActorId UUID actor) {
        return edits.getLastEntry(actor);
    }

    @PutMapping(LAST + ENTRY_ID)
    public EntryResult edit(@ActorId UUID actor, @PathVariable UUID entryId, @RequestBody @Valid EditInput input) {
        return EntryResult.from(edits.updateLastEntry(actor, entryId, input.revision(), input.entry().toPort()));
    }

    @PostMapping(ENTRY_ID + "/confirm")
    public Decision confirm(@ActorId UUID actor, @PathVariable UUID entryId, @RequestBody @Valid Revision input) {
        return new Decision(confirmations.confirm(actor, entryId, input.revision()));
    }

    @PostMapping(ENTRY_ID + "/reject")
    public Decision reject(@ActorId UUID actor, @PathVariable UUID entryId, @RequestBody @Valid Revision input) {
        return new Decision(confirmations.reject(actor, entryId, input.revision()));
    }

    public record Revision(@NotNull @PositiveOrZero Integer revision) {}

    public record EditInput(@NotNull @PositiveOrZero Integer revision, @NotNull @Valid EntryInput entry) {}

    public record Decision(BoardEntryConfirmationOutcome outcome) {}
}
