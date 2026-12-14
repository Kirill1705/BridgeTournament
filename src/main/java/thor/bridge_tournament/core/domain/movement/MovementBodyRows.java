package thor.bridge_tournament.core.domain.movement;

import thor.bridge_tournament.core.exception.DomainValidationException;

import java.util.ArrayList;
import java.util.List;

public final class MovementBodyRows {
    private MovementBodyRows() {}

    public static List<MovementBodyNode> decode(int[][] rows, int pairsCount) {
        int tables = pairsCount / 2;
        if (tables == 0) throw new DomainValidationException("В шаблоне движения нужно указать не менее двух пар.");
        List<MovementBodyNode> nodes = new ArrayList<>(rows.length);
        for (int i = 0; i < rows.length; i++) {
            int[] row = rows[i];
            if (row == null || row.length != 3 && row.length != 5) {
                throw new DomainValidationException("В каждой встрече укажите пары NS и EW и набор сдач. Тур и стол указываются вместе.");
            }
            int round = row.length == 3 ? i / tables + 1 : row[3];
            int table = row.length == 3 ? i % tables : row[4];
            nodes.add(new MovementBodyNode(row[0], row[1], row[2], round, table));
        }
        return nodes;
    }

    public static int[][] encode(List<MovementBodyNode> nodes, int pairsCount) {
        int tables = pairsCount / 2;
        int[][] rows = new int[nodes.size()][];
        for (int i = 0; i < nodes.size(); i++) {
            MovementBodyNode node = nodes.get(i);
            rows[i] = node.roundNumber() == i / tables + 1 && node.tableNumber() == i % tables
                    ? new int[]{node.ns(), node.ew(), node.boardSetNumber()}
                    : new int[]{node.ns(), node.ew(), node.boardSetNumber(), node.roundNumber(), node.tableNumber()};
        }
        return rows;
    }
}
