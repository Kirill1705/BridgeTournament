package thor.bridge_tournament.core.port.dto.board;

import thor.bridge_tournament.core.domain.board.BoardEntryStatus;

import java.util.Map;

/** Result relative to the declarer's contract for each legal lead, keyed by suit and PBN rank (sT, hA). */
public record OpeningLeadsDto(String contract, String declarer, String leader, Map<String, Integer> results) {
    public OpeningLeadsDto {
        results = Map.copyOf(results);
        if (results.size() != 13) throw new IllegalArgumentException("Для анализа нужны все 13 карт атакующего");
    }

    public static boolean applicable(BoardEntryDto entry) {
        return entry.status() == BoardEntryStatus.APPROVED && entry.declarer() != null
                && !"pass".equalsIgnoreCase(entry.contract()) && entry.board().deal() != null
                && entry.board().deal().hands().size() == 4;
    }
}
