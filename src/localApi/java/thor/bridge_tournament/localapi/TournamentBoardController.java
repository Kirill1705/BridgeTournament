package thor.bridge_tournament.localapi;

import jakarta.validation.Valid;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import thor.bridge_tournament.core.domain.board.Direction;
import thor.bridge_tournament.core.domain.board.PairSide;
import thor.bridge_tournament.core.port.dto.board.BoardHandContextDto;
import thor.bridge_tournament.core.port.dto.board.BoardHandResultDto;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentEntryConflictDto;
import thor.bridge_tournament.core.port.input.BoardDealService;
import thor.bridge_tournament.core.port.input.BoardMinimaxService;
import thor.bridge_tournament.core.port.input.BoardProtocolService;
import thor.bridge_tournament.core.port.input.TournamentBoardEntryService;
import thor.bridge_tournament.core.port.input.TournamentEntryOptionsService;
import thor.bridge_tournament.localapi.ApiModels.CreatedId;
import thor.bridge_tournament.localapi.ApiModels.EntryInput;
import thor.bridge_tournament.localapi.ApiModels.EntryResult;
import thor.bridge_tournament.localapi.ApiModels.Hand;
import thor.bridge_tournament.localapi.ApiModels.HandInput;
import thor.bridge_tournament.localapi.ApiModels.HandResolution;
import thor.bridge_tournament.localapi.ApiModels.HandSaved;
import thor.bridge_tournament.localapi.ApiModels.PbnInput;
import thor.bridge_tournament.localapi.ApiModels.Protocol;
import thor.bridge_tournament.localapi.security.ActorId;

import java.util.List;
import java.util.UUID;

import static thor.bridge_tournament.localapi.ApiPaths.*;

@RestController
@RequestMapping(CURRENT_TOURNAMENT)
public class TournamentBoardController {
    private static final String BOARD = BOARDS + BOARD_NUMBER;
    private final BoardDealService hands;
    private final TournamentBoardEntryService entries;
    private final TournamentEntryOptionsService options;
    private final BoardMinimaxService minimax;
    private final BoardProtocolService protocols;

    public TournamentBoardController(BoardDealService hands, TournamentBoardEntryService entries, TournamentEntryOptionsService options,
                                     BoardMinimaxService minimax, BoardProtocolService protocols) {
        this.hands = hands;
        this.entries = entries;
        this.options = options;
        this.minimax = minimax;
        this.protocols = protocols;
    }

    @PostMapping(DIRECTOR + BOARDS + "/pbn-imports")
    public ImportedBoards importPbn(@ActorId UUID actor, @RequestBody @Valid PbnInput input) {
        return new ImportedBoards(hands.addPbn(actor, input.pbn()));
    }

    @GetMapping(BOARDS + "/hand-context")
    public BoardHandContextDto handContext(@ActorId UUID actor) {
        return hands.getHandContext(actor);
    }

    @GetMapping(BOARD + PROTOCOL)
    public Protocol protocol(@ActorId UUID actor, @PathVariable @Positive int boardNumber) {
        return Protocol.from(protocols.getByNumber(actor, boardNumber));
    }

    @GetMapping(BOARD + HAND)
    public Hand hand(@ActorId UUID actor, @RequestParam UUID tournamentId, @PathVariable @Positive int boardNumber,
                     @PathVariable Direction direction) {
        return new Hand(hands.getHandForEntry(actor, tournamentId, boardNumber, direction));
    }

    @PutMapping(BOARD + HAND)
    public HandSaved setHand(@ActorId UUID actor, @RequestParam UUID tournamentId, @PathVariable @Positive int boardNumber,
                            @PathVariable Direction direction, @RequestBody @Valid HandInput input) {
        return new HandSaved(hands.setHand(actor, tournamentId, boardNumber, direction, input.hand(), input.confirmedPreviousHand()));
    }

    @PostMapping(BOARD + HAND + HAND_RESOLUTION)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void resolveHand(@ActorId UUID actor, @RequestParam UUID tournamentId, @PathVariable @Positive int boardNumber,
                            @PathVariable Direction direction, @RequestBody @Valid HandResolution input) {
        hands.resolveHandConflict(actor, tournamentId, boardNumber, direction, input.hand(), input.confirmedPreviousHand(),
                input.confirmation());
    }

    @DeleteMapping(BOARD + DEAL)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void clear(@ActorId UUID actor, @PathVariable @Positive int boardNumber) {
        hands.clearDealByNumber(actor, boardNumber);
    }

    @PostMapping(BOARD + RESTORE)
    public BoardHandResultDto restore(@ActorId UUID actor, @RequestParam UUID tournamentId, @PathVariable @Positive int boardNumber) {
        return hands.restoreHand(actor, tournamentId, boardNumber);
    }

    @PostMapping(BOARD + MINIMAX)
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void minimax(@ActorId UUID actor, @RequestParam UUID tournamentId, @PathVariable @Positive int boardNumber) {
        minimax.calculate(actor, tournamentId, boardNumber);
    }

    @GetMapping(PLAYER + BOARD + "/opponents")
    public List<PairDto> opponents(@ActorId UUID actor, @PathVariable @Positive int boardNumber) {
        return options.getAvailableOpponents(actor, boardNumber);
    }

    @GetMapping(DIRECTOR + BOARD + "/entry-pairs")
    public List<PairDto> directorEntryPairs(@ActorId UUID actor, @PathVariable @Positive int boardNumber,
                                           @RequestParam(required = false) UUID firstPairPlayerId) {
        return options.getAvailablePairsByTd(actor, boardNumber, firstPairPlayerId);
    }

    @GetMapping(DIRECTOR + "/entry-options")
    public DirectorEntryOptions directorEntryOptions(@ActorId UUID actor) {
        return new DirectorEntryOptions(options.getDirectorEntryContext(actor).withMovement());
    }

    @PostMapping(PLAYER + BOARD + ENTRIES)
    @ResponseStatus(HttpStatus.CREATED)
    public EntryResult addPlayerEntry(@ActorId UUID actor, @PathVariable @Positive int boardNumber,
                                      @RequestBody @Valid PlayerEntry input) {
        return EntryResult.from(entries.addTournamentBoardEntryForPlayer(actor, boardNumber, input.entry().toPort(),
                input.opponentId(), input.pairSide()));
    }

    @PutMapping(DIRECTOR + BOARD + ENTRIES)
    public EntryResult putDirectorEntry(@ActorId UUID actor, @PathVariable @Positive int boardNumber,
                                        @RequestBody @Valid DirectorEntry input) {
        return EntryResult.from(entries.addTournamentBoardEntryByTd(actor, boardNumber, input.entry().toPort(),
                input.firstPairPlayerId(), input.secondPairPlayerId(), input.confirmedConflicts()));
    }

    public record ImportedBoards(int count) {}

    public record DirectorEntryOptions(boolean withMovement) {}

    public record PlayerEntry(@NotNull @Valid EntryInput entry, UUID opponentId, PairSide pairSide) {}

    public record DirectorEntry(@NotNull @Valid EntryInput entry, @NotNull UUID firstPairPlayerId,
                                @NotNull UUID secondPairPlayerId, List<@NotNull TournamentEntryConflictDto> confirmedConflicts) {
        public DirectorEntry {
            confirmedConflicts = confirmedConflicts == null ? List.of() : confirmedConflicts;
        }
    }
}
