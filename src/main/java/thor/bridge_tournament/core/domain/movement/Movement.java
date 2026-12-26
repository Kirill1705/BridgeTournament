package thor.bridge_tournament.core.domain.movement;

import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import thor.bridge_tournament.core.domain.tournament.MovementType;
import thor.bridge_tournament.core.domain.tournament.TournamentNode;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.exception.TournamentParticipationException;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Getter
@Slf4j
public class Movement {
    private final MovementType type;
    private final int pairsCount;
    private final int roundsCount;
    private final int boardSetCount;

    private final List<MovementBodyNode> body;

    public Movement(MovementType type, int pairsCount, int roundsCount, List<MovementBodyNode> body) {
        this.type = type;
        this.pairsCount = pairsCount;
        this.roundsCount = roundsCount;
        if (type == null) {
            throw new DomainValidationException("Не указан тип движения");
        }
        this.boardSetCount = new MovementValidator().validate(type, pairsCount, roundsCount, body);
        this.body = List.copyOf(body);
    }

    public List<TournamentNode> scheduleTournament(BoardSelector selector, List<PairDto> pairs, UUID tournamentId) {
        if (pairs.size() < 2) {
            throw new TournamentParticipationException(tournamentId, TournamentParticipationException.Reason.NOT_ENOUGH_PAIRS);
        }
        int byeSize = 1;
        if (type == MovementType.TEAM_ROUND_ROBIN) {
            byeSize = pairsCount % 4 == 0 ? 2 : 0;
        }
        if (pairs.size() != pairsCount && pairs.size() != pairsCount - byeSize) {
            throw new DomainValidationException("Число пар не подходит для выбранного движения.");
        }
        if (selector.rounds() != boardSetCount) {
            throw new DomainValidationException("Количество наборов сдач не соответствует движению");
        }
        for (int i = 0; i < boardSetCount; i++) {
            if (selector.select(i).isEmpty()) {
                throw new DomainValidationException("В каждом наборе движения должна быть хотя бы одна сдача");
            }
        }
        List<TournamentNode> nodes = new ArrayList<>();
        // With an odd number of pairs each Howell round has one bye. Rows are validated in table order.
        int lastTable = pairsCount / 2 - 1;
        int vacantTable = lastTable;
        for (MovementBodyNode movementNode: body) {
            // An unfilled slot represents a bye and never creates a meeting.
            if (movementNode.ns() > pairs.size() || movementNode.ew() > pairs.size()) {
                if (type == MovementType.HOWELL) vacantTable = movementNode.tableNumber();
                continue;
            }
            int table = movementNode.tableNumber();
            if (type == MovementType.HOWELL && table == lastTable && vacantTable != lastTable) {
                table = vacantTable;
                log.info("movement_table_compacted tournament_id={} round={} from_table={} to_table={} board_set={} ns_pair_id={} ew_pair_id={}",
                        tournamentId, movementNode.roundNumber(), lastTable + 1, table + 1, movementNode.boardSetNumber(),
                        pairs.get(movementNode.ns() - 1).id(), pairs.get(movementNode.ew() - 1).id());
                vacantTable = lastTable;
            }
            nodes.add(new TournamentNode(
                    null,
                    tournamentId,
                    movementNode.roundNumber(),
                    table,
                    selector.select(movementNode.boardSetNumber() - 1),
                    pairs.get(movementNode.ns() - 1), pairs.get(movementNode.ew() - 1)
            ));
        }
        return nodes;
    }
}
