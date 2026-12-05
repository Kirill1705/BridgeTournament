package thor.bridge_tournament.localapi;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.movement.PairMovementEntryDto;
import thor.bridge_tournament.core.port.dto.movement.PairMovementNextRoundInfo;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.input.MovementService;
import thor.bridge_tournament.localapi.security.ActorId;

import java.util.List;
import java.util.UUID;

import static thor.bridge_tournament.localapi.ApiPaths.*;

@RestController
@RequestMapping(CURRENT_TOURNAMENT)
public class MovementController {
    private static final String MOVEMENT = "/movement";
    private static final String WITHDRAWALS = DIRECTOR + "/withdrawals";
    private final MovementService movements;

    public MovementController(MovementService movements) {
        this.movements = movements;
    }

    @GetMapping(PLAYER + MOVEMENT)
    public List<PairMovementEntryDto> playerCard(@ActorId UUID actor) {
        return movements.getMovementCard(actor);
    }

    @GetMapping(PLAYER + MOVEMENT + "/next-round")
    public PairMovementNextRoundInfo nextRound(@ActorId UUID actor) {
        return movements.getMovementNextRound(actor);
    }

    @GetMapping(DIRECTOR + PLAYERS + PLAYER_ID + MOVEMENT)
    public List<PairMovementEntryDto> directorCard(@ActorId UUID actor, @PathVariable UUID playerId) {
        return movements.getMovementCardByTd(actor, playerId);
    }

    @GetMapping(WITHDRAWALS + "/pairs")
    public List<PairDto> withdrawalPairs(@ActorId UUID actor) {
        return movements.getPairsForWithdrawal(actor);
    }

    @PostMapping(WITHDRAWALS)
    public Withdrawal withdraw(@ActorId UUID actor, @RequestBody @Valid WithdrawalInput input) {
        return new Withdrawal(movements.withdrawBoard(actor, input.playerId(), input.boardNumber(), input.confirmedEntry()));
    }

    public record WithdrawalInput(@NotNull UUID playerId, @NotNull @Positive Integer boardNumber, BoardEntryDto confirmedEntry) {}

    public record Withdrawal(boolean removedExistingResult) {}
}
