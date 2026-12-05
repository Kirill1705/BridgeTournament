package thor.bridge_tournament.localapi;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import thor.bridge_tournament.core.domain.board.Direction;
import thor.bridge_tournament.core.port.dto.board.BoardHandResultDto;
import thor.bridge_tournament.core.port.input.BoardDealService;
import thor.bridge_tournament.core.port.input.BoardEntryService;
import thor.bridge_tournament.core.port.input.BoardMinimaxService;
import thor.bridge_tournament.core.port.input.BoardProtocolService;
import thor.bridge_tournament.core.port.input.BoardService;
import thor.bridge_tournament.localapi.ApiModels.CreatedId;
import thor.bridge_tournament.localapi.ApiModels.EntryInput;
import thor.bridge_tournament.localapi.ApiModels.EntryResult;
import thor.bridge_tournament.localapi.ApiModels.Hand;
import thor.bridge_tournament.localapi.ApiModels.HandInput;
import thor.bridge_tournament.localapi.ApiModels.HandResolution;
import thor.bridge_tournament.localapi.ApiModels.HandSaved;
import thor.bridge_tournament.localapi.ApiModels.Protocol;
import thor.bridge_tournament.localapi.security.ActorId;

import java.util.UUID;

import static thor.bridge_tournament.localapi.ApiPaths.*;

@RestController
@RequestMapping(ROOT + BOARDS)
public class BoardController {
    private final BoardService boards;
    private final BoardDealService hands;
    private final BoardEntryService entries;
    private final BoardMinimaxService minimax;
    private final BoardProtocolService protocols;

    public BoardController(BoardService boards, BoardDealService hands, BoardEntryService entries,
                           BoardMinimaxService minimax, BoardProtocolService protocols) {
        this.boards = boards;
        this.hands = hands;
        this.entries = entries;
        this.minimax = minimax;
        this.protocols = protocols;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public CreatedId<Integer> add(@RequestBody @Valid BoardInput input) {
        return new CreatedId<>(input.pbn() == null ? boards.addBoard(input.number()) : boards.addBoard(input.number(), input.pbn()));
    }

    @GetMapping(BOARD_ID + PROTOCOL)
    public Protocol protocol(@ActorId UUID actor, @PathVariable @Positive int boardId) {
        return Protocol.from(protocols.getById(actor, boardId));
    }

    @PostMapping(BOARD_ID + ENTRIES + "/imp")
    @ResponseStatus(HttpStatus.CREATED)
    public EntryResult addImp(@ActorId UUID actor, @PathVariable @Positive int boardId, @RequestBody @Valid ImpEntry input) {
        return EntryResult.from(entries.addBoardEntryImps(actor, boardId, input.entry().toPort(), input.trimFraction()));
    }

    @PostMapping(BOARD_ID + ENTRIES + "/mp")
    @ResponseStatus(HttpStatus.CREATED)
    public EntryResult addMp(@ActorId UUID actor, @PathVariable @Positive int boardId, @RequestBody @Valid EntryInput input) {
        return EntryResult.from(entries.addBoardEntryMp(actor, boardId, input.toPort()));
    }

    @GetMapping(BOARD_ID + HAND)
    public Hand hand(@ActorId UUID actor, @PathVariable @Positive int boardId, @PathVariable Direction direction) {
        return new Hand(hands.getHandForEntry(actor, boardId, direction));
    }

    @PutMapping(BOARD_ID + HAND)
    public HandSaved setHand(@ActorId UUID actor, @PathVariable @Positive int boardId, @PathVariable Direction direction,
                            @RequestBody @Valid HandInput input) {
        return new HandSaved(hands.setHand(actor, boardId, direction, input.hand(), input.confirmedPreviousHand()));
    }

    @PostMapping(BOARD_ID + HAND + HAND_RESOLUTION)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void resolveHand(@ActorId UUID actor, @PathVariable @Positive int boardId, @PathVariable Direction direction,
                            @RequestBody @Valid HandResolution input) {
        hands.resolveHandConflict(actor, boardId, direction, input.hand(), input.confirmedPreviousHand(), input.confirmation());
    }

    @DeleteMapping(BOARD_ID + DEAL)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void clear(@ActorId UUID actor, @PathVariable @Positive int boardId) {
        hands.clearDealById(actor, boardId);
    }

    @PostMapping(BOARD_ID + RESTORE)
    public BoardHandResultDto restore(@ActorId UUID actor, @PathVariable @Positive int boardId) {
        return hands.restoreHand(actor, boardId);
    }

    @PostMapping(BOARD_ID + MINIMAX)
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void minimax(@ActorId UUID actor, @PathVariable @Positive int boardId) {
        minimax.calculate(actor, boardId);
    }

    public record BoardInput(@NotNull @Positive Integer number, String pbn) {}

    public record ImpEntry(@NotNull @Valid EntryInput entry,
                           @DecimalMin("0") @DecimalMax(value = "0.5", inclusive = false) Double trimFraction) {}
}
