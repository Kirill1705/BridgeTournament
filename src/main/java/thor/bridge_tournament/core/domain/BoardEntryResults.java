package thor.bridge_tournament.core.domain;

import thor.bridge_tournament.core.domain.board.BoardEntryStatus;
import thor.bridge_tournament.core.domain.board.BoardEntry;
import thor.bridge_tournament.core.domain.tournament.BoardCalculator;
import thor.bridge_tournament.core.mapping.BoardEntryMapper;
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.board.PairBoardResult;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentProtocolDto;

import java.util.List;
import java.util.Map;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.stream.Collectors;

public final class BoardEntryResults {
    private BoardEntryResults() {}

    public static PairBoardResult calculate(BoardEntryDto entry, List<BoardEntryDto> entries,
                                             BoardCalculator calculator, String countType) {
        BoardEntry domainEntry = BoardEntryMapper.fromDto(entry);
        BoardEntryDto actual = BoardEntryMapper.toDto(domainEntry);
        if (entry.status() == BoardEntryStatus.DRAFT) {
            return new PairBoardResult(entry.id(), countType, actual.points(), 0d, Map.of(), actual, domainEntry.leadWarning());
        }
        Map<BoardEntryDto, Double> protocol = calculateProtocol(entries, calculator);
        double points = protocol.entrySet().stream().filter(row -> row.getKey().id().equals(entry.id()))
                .findFirst().orElseThrow().getValue();
        return new PairBoardResult(entry.id(), countType, actual.points(), points, protocol, actual, domainEntry.leadWarning());
    }

    public static Map<BoardEntryDto, Double> calculateProtocol(List<BoardEntryDto> entries, BoardCalculator calculator) {
        List<BoardEntry> approved = entries.stream().filter(row -> row.status() == BoardEntryStatus.APPROVED)
                .map(BoardEntryMapper::fromDto).toList();
        return sortProtocol(calculator.calculate(approved).entrySet().stream().collect(Collectors.toMap(
                row -> BoardEntryMapper.toDto(row.getKey()), Map.Entry::getValue)));
    }

    public static Map<BoardEntryDto, Double> sortProtocol(Map<BoardEntryDto, Double> protocol) {
        var ordered = new LinkedHashMap<BoardEntryDto, Double>();
        protocol.entrySet().stream().sorted(Comparator
                .comparingDouble((Map.Entry<BoardEntryDto, Double> row) -> row.getValue()).reversed()
                .thenComparing(row -> row.getKey().id()))
                .forEach(row -> ordered.put(row.getKey(), row.getValue()));
        return Collections.unmodifiableMap(ordered);
    }

    public static List<TournamentProtocolDto> tournamentProtocols(List<BoardDto> boards, Map<BoardEntryDto, Double> results,
                                                                  String countType) {
        Map<Integer, Map<BoardEntryDto, Double>> protocols = new HashMap<>();
        for (Map.Entry<BoardEntryDto, Double> entry : results.entrySet()) {
            BoardEntryDto boardEntry = entry.getKey();
            protocols.computeIfAbsent(boardEntry.board().id(), id -> new HashMap<>()).put(boardEntry, entry.getValue());
        }
        return boards.stream().sorted(Comparator.comparingInt(BoardDto::number).thenComparing(BoardDto::id))
                .map(board -> new TournamentProtocolDto(board, sortProtocol(protocols.getOrDefault(board.id(), Map.of())), countType))
                .toList();
    }
}
