package thor.bridge_tournament.core.domain.movement;

import lombok.Getter;
import thor.bridge_tournament.core.domain.tournament.MovementType;
import thor.bridge_tournament.core.domain.tournament.TournamentNode;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.exception.TournamentParticipationException;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Getter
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
        for (MovementBodyNode movementNode: body) {
            // An unfilled slot represents a bye and never creates a meeting.
            if (movementNode.ns() > pairs.size() || movementNode.ew() > pairs.size()) {
                continue;
            }
            nodes.add(new TournamentNode(
                    null,
                    tournamentId,
                    movementNode.roundNumber(),
                    movementNode.tableNumber(),
                    selector.select(movementNode.boardSetNumber() - 1),
                    pairs.get(movementNode.ns() - 1), pairs.get(movementNode.ew() - 1)
            ));
        }
        return nodes;
    }
}
