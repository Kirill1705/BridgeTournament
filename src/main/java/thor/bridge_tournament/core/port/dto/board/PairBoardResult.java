package thor.bridge_tournament.core.port.dto.board;

import java.util.Map;
import java.util.UUID;
import thor.bridge_tournament.core.domain.board.BoardEntryStatus;
import thor.bridge_tournament.core.port.dto.tournament_result.TeamBoardProtocolDto;

public record PairBoardResult(UUID entryId, String countType, int points, double duplicatePoints,
                              Map<BoardEntryDto, Double> protocol, BoardEntryDto entry, String warning,
                              TeamBoardProtocolDto teamProtocol, OpeningLeadsDto openingLeads) {
    public PairBoardResult(UUID entryId, String countType, int points, double duplicatePoints,
                           Map<BoardEntryDto, Double> protocol, BoardEntryDto entry, String warning) {
        this(entryId, countType, points, duplicatePoints, protocol, entry, warning, null, null);
    }

    public PairBoardResult(UUID entryId, String countType, int points, double duplicatePoints,
                           Map<BoardEntryDto, Double> protocol, BoardEntryDto entry) {
        this(entryId, countType, points, duplicatePoints, protocol, entry, null);
    }
    public PairBoardResult(UUID entryId, String countType, int points, double duplicatePoints, Map<BoardEntryDto, Double> protocol) {
        this(entryId, countType, points, duplicatePoints, protocol,
                protocol.keySet().stream().filter(row -> row.id().equals(entryId)).findFirst().orElse(null));
    }

    public BoardEntryStatus status() {
        return entry == null ? BoardEntryStatus.APPROVED : entry.status();
    }

    public int revision() {
        return entry == null ? 0 : entry.revision();
    }

    public PairBoardResult withTeamProtocol(TeamBoardProtocolDto team) {
        return new PairBoardResult(entryId, countType, points, duplicatePoints, protocol, entry, warning, team, openingLeads);
    }

    public PairBoardResult withOpeningLeads(OpeningLeadsDto leads) {
        return new PairBoardResult(entryId, countType, points, duplicatePoints, protocol, entry, warning, teamProtocol, leads);
    }
}
