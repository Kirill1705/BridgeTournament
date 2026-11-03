package thor.bridge_tournament.core.service;

import lombok.AllArgsConstructor;
import thor.bridge_tournament.core.domain.BoardEntryResults;
import thor.bridge_tournament.core.domain.board.BoardEntry;
import thor.bridge_tournament.core.domain.board.PairSide;
import thor.bridge_tournament.core.domain.CurrentTournamentManager;
import thor.bridge_tournament.core.domain.tournament.PairWithResult;
import thor.bridge_tournament.core.domain.tournament.MasterPointsCalculator;
import thor.bridge_tournament.core.domain.tournament.Tournament;
import thor.bridge_tournament.core.domain.tournament.CountType;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.exception.TournamentNotFoundException;
import thor.bridge_tournament.core.mapping.BoardEntryMapper;
import thor.bridge_tournament.core.mapping.TournamentMapper;
import thor.bridge_tournament.core.port.dto.tournament_result.PairTournamentResultDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentProtocolDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentResultsDto;
import thor.bridge_tournament.core.port.dto.tournament_result.PersonalTournamentResultsDto;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.input.TournamentResultService;
import thor.bridge_tournament.core.port.output.repository.BoardEntryRepository;
import thor.bridge_tournament.core.port.output.repository.BoardRepository;
import thor.bridge_tournament.core.port.output.repository.PairRepository;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.Comparator;
import java.util.HashMap;

@AllArgsConstructor
public class TournamentResultServiceImpl implements TournamentResultService {
    private final CurrentTournamentManager currentTournamentManager;
    private final BoardEntryRepository boardEntryRepository;
    private final BoardRepository boardRepository;
    private final PairRepository pairRepository;

    @Override
    public List<PairTournamentResultDto> getRanks(UUID userId) {
        return getResults(userId).ranks();
    }

    @Override
    public TournamentResultsDto getResults(UUID userId) {
        Tournament tournament = getCurrentTournament(userId);
        var results = calculate(tournament);
        return getResults(tournament, results, results.isEmpty() ? List.of() : participants(tournament));
    }

    private TournamentResultsDto getResults(Tournament tournament, Map<BoardEntry, Double> results, List<PairDto> participants) {
        List<PairWithResult> tournamentResults = tournament.getCountType().createTournamentCalculator().calculate(results).stream()
                .sorted(Comparator.comparingDouble(PairWithResult::result).reversed().thenComparing(pair -> pair.pair().id())).toList();
        Map<UUID, Integer> masterPoints = Map.of();
        if (!tournamentResults.isEmpty()) {
            int boardCount = tournament.getBoards() != null ? tournament.getBoards()
                    : (int) results.keySet().stream().map(entry -> entry.getBoard().getNumber()).distinct().count();
            masterPoints = new MasterPointsCalculator().calculate(tournamentResults, participants, boardCount);
        }
        List<PairTournamentResultDto> extendedResults = new ArrayList<>();
        int rank = 1;
        double previousPoints = Double.NaN;
        for (PairWithResult pair: tournamentResults) {
            if (Double.compare(pair.result(), previousPoints) != 0) {
                rank = extendedResults.size() + 1;
            }
            extendedResults.add(new PairTournamentResultDto(
                    rank,
                    pair.pair(),
                    pair.result(),
                    tournament.getCountType().getFormatStandardName(),
                    masterPoints.getOrDefault(pair.pair().id(), 0)
            ));
            previousPoints = pair.result();
        }
        return new TournamentResultsDto(TournamentMapper.toDto(tournament), extendedResults);
    }

    @Override
    public List<TournamentProtocolDto> getProtocols(UUID userId) {
        Tournament tournament = getCurrentTournament(userId);
        List<BoardDto> boards = boardRepository.getBoardsForTournament(tournament.getUuid());
        Map<BoardEntry, Double> results = calculate(tournament);
        Map<Integer, Map<BoardEntryDto, Double>> protocols = new HashMap<>();
        for (var entry : results.entrySet()) {
            var boardEntry = BoardEntryMapper.toDto(entry.getKey());
            protocols.computeIfAbsent(boardEntry.board().id(), id -> new HashMap<>()).put(boardEntry, entry.getValue());
        }
        return boards.stream().sorted(Comparator.comparingInt(BoardDto::number).thenComparing(BoardDto::id))
                .map(board -> new TournamentProtocolDto(board, BoardEntryResults.sortProtocol(protocols.getOrDefault(board.id(), Map.of())),
                        tournament.getCountType().getFormatStandardName()))
                .toList();
    }

    @Override
    public PersonalTournamentResultsDto getPersonalResults(UUID playerId) {
        var tournament = currentTournamentManager.getByPlayerId(playerId);
        tournament.checkPersonalResultsAvailable();
        return personalResults(tournament, playerId);
    }

    @Override
    public PersonalTournamentResultsDto getPersonalResultsByTd(UUID tdId, UUID playerId) {
        var tournament = currentTournamentManager.getByTd(tdId);
        tournament.checkDirector(tdId);
        return personalResults(tournament, playerId);
    }

    private PersonalTournamentResultsDto personalResults(Tournament tournament, UUID playerId) {
        var participants = participants(tournament);
        var pair = participants.stream().filter(candidate -> candidate.firstPlayer().id().equals(playerId)
                || candidate.secondPlayer().id().equals(playerId)).findFirst()
                .orElseThrow(() -> new DomainValidationException("Игрок не состоит в паре выбранного турнира"));
        var results = calculate(tournament);
        var rows = new ArrayList<PersonalTournamentResultsDto.BoardResult>();
        for (var value : results.entrySet()) {
            var entry = value.getKey();
            boolean ns = entry.getNs().id().equals(pair.id());
            if (!ns && !entry.getEw().id().equals(pair.id())) continue;
            double points = ns ? value.getValue() : tournament.getCountType() == CountType.MP
                    ? 100d - value.getValue() : -value.getValue();
            rows.add(new PersonalTournamentResultsDto.BoardResult(BoardEntryMapper.toDto(entry),
                    ns ? PairSide.NS : PairSide.EW, ns ? entry.getEw() : entry.getNs(), points));
        }
        rows.sort(Comparator.comparingInt((PersonalTournamentResultsDto.BoardResult row) -> row.entry().board().number())
                .thenComparing(row -> row.entry().board().id()).thenComparing(row -> row.entry().id()));
        var rank = getResults(tournament, results, participants).ranks().stream()
                .filter(result -> result.pair().id().equals(pair.id())).findFirst().orElse(null);
        return new PersonalTournamentResultsDto(TournamentMapper.toDto(tournament), pair, rows, rank);
    }

    private List<PairDto> participants(Tournament tournament) {
        return pairRepository.filterByIds(currentTournamentManager.getTournamentRepository().getAllPairs(tournament.getUuid()));
    }

    private Map<BoardEntry, Double> calculate(Tournament tournament) {
        var entries = boardEntryRepository.findByTournamentId(tournament.getUuid()).stream().map(BoardEntryMapper::fromDto).toList();
        return tournament.getCountType().createCalculator().calculate(entries);
    }

    private Tournament getCurrentTournament(UUID userId) {
        Tournament tournament;
        try {
            tournament = currentTournamentManager.getByPlayerId(userId);
        } catch (TournamentNotFoundException e) {
            tournament = currentTournamentManager.getByTd(userId);
        }
        tournament.checkResultsAvailable(userId);
        return tournament;
    }
}
