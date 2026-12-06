package thor.bridge_tournament.core.domain.movement;

import thor.bridge_tournament.core.exception.*;
import thor.bridge_tournament.core.domain.tournament.MovementType;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class MovementValidator {
    public void validate(int pairsCount, int roundsCount, List<MovementBodyNode> nodes) {
        validate(MovementType.HOWELL, pairsCount, roundsCount, nodes);
    }

    public void validate(MovementType type, int pairsCount, int roundsCount, List<MovementBodyNode> nodes) {
        if (pairsCount < 2 || pairsCount % 2 != 0) {
            throw new DomainValidationException("В шаблоне движения должно быть чётное число пар, не менее двух");
        }
        if (roundsCount <= 0) {
            throw new DomainValidationException("Количество туров должно быть положительным");
        }
        int tablesCount = pairsCount / 2;
        if (nodes == null || nodes.size() != (long) roundsCount * tablesCount) {
            throw new DomainValidationException("В каждом туре шаблона должны быть встречи для всех пар");
        }
        for (int i = 0; i < nodes.size(); i++) {
            MovementBodyNode node = nodes.get(i);
            if (node == null || node.ns() <= 0 || node.ew() <= 0 || node.ns() > pairsCount || node.ew() > pairsCount) {
                throw new DomainValidationException("Номер пары должен быть от 1 до количества пар");
            }
            if (node.boardSetNumber() <= 0 || node.boardSetNumber() > roundsCount) {
                throw new DomainValidationException("Номер набора сдач должен быть от 1 до количества туров");
            }
            if (node.roundNumber() != i / tablesCount + 1 || node.tableNumber() != i % tablesCount) {
                throw new DomainValidationException("Встречи должны идти по турам и столам; столы нумеруются с 0");
            }
        }
        if (type == MovementType.TEAM_ROUND_ROBIN) {
            validateTeamRounds(tablesCount, roundsCount, nodes);
        } else {
            validate(nodes);
        }
    }

    private void validateTeamRounds(int teams, int rounds, List<MovementBodyNode> nodes) {
        if (teams % 2 != 0 || rounds >= teams) {
            throw new DomainValidationException("Командный шаблон требует чётное число мест для команд и меньше туров, чем мест");
        }
        Set<NumberPair> matches = new HashSet<>();
        for (MovementBodyNode node : nodes) {
            int home = node.tableNumber();
            int away = (node.ew() - 1) / 2;
            if (node.ns() != 2 * home + 1 || node.ew() % 2 != 0 || home == away
                    || node.boardSetNumber() != node.roundNumber()) {
                throw new DomainValidationException("В командном шаблоне NS остаётся за своим столом, а обе пары играют набор своего тура");
            }
            MovementBodyNode otherTable = nodes.get((node.roundNumber() - 1) * teams + away);
            if (otherTable.ew() != 2 * home + 2) {
                throw new DomainValidationException("В командном матче должен быть ответный стол с противоположными осями");
            }
            if (home < away && !matches.add(new NumberPair(home, away))) {
                throw new DomainValidationException("В командном движении соперники не должны повторяться");
            }
        }
    }

    public void validate(Collection<MovementBodyNode> nodes) {
        Set<NumberPair> usedOpps = new HashSet<>();
        Set<NumberPair> usedDeals = new HashSet<>();
        Set<NumberPair> usedBoards = new HashSet<>();
        Set<NumberPair> usedTables = new HashSet<>();
        Set<NumberPair> pairUsed = new HashSet<>();
        for (MovementBodyNode node: nodes) {
            if (node.ns() == node.ew()) {
                throw new DomainValidationException("Пара не может играть сама с собой");
            }
            if (usedOpps.contains(new NumberPair(node.ns(), node.ew())) || usedOpps.contains(new NumberPair(node.ew(), node.ns()))) {
                throw new PairUniqueMovementException(node.ns(), node.ew());
            }
            usedOpps.add(new NumberPair(node.ns(), node.ew()));
            usedOpps.add(new NumberPair(node.ew(), node.ns()));
            if (usedDeals.contains(new NumberPair(node.boardSetNumber(), node.ns()))) {
                throw new DealsUniqueMovementException(node.boardSetNumber(), node.ns());
            }
            if (usedDeals.contains(new NumberPair(node.boardSetNumber(), node.ew()))) {
                throw new DealsUniqueMovementException(node.boardSetNumber(), node.ew());
            }
            usedDeals.add(new NumberPair(node.boardSetNumber(), node.ns()));
            usedDeals.add(new NumberPair(node.boardSetNumber(), node.ew()));
            if (usedBoards.contains(new NumberPair(node.boardSetNumber(), node.roundNumber()))) {
                throw new TheSameBoardInRoundException(node.boardSetNumber());
            }
            usedBoards.add(new NumberPair(node.boardSetNumber(), node.roundNumber()));
            if (usedTables.contains(new NumberPair(node.tableNumber(), node.roundNumber()))) {
                throw new TheSameTableInRoundException(node.roundNumber(), node.tableNumber());
            }
            usedTables.add(new NumberPair(node.tableNumber(), node.roundNumber()));
            if (pairUsed.contains(new NumberPair(node.roundNumber(), node.ns()))) {
                throw new PairTableUniqueException(node.ns(), node.roundNumber());
            }
            if (pairUsed.contains(new NumberPair(node.roundNumber(), node.ew()))) {
                throw new PairTableUniqueException(node.ew(), node.roundNumber());
            }
            pairUsed.add(new NumberPair(node.roundNumber(), node.ns()));
            pairUsed.add(new NumberPair(node.roundNumber(), node.ew()));
        }
    }

    private record NumberPair(int first, int second) {}
}
