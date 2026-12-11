package thor.bridge_tournament.core.service;

import lombok.AllArgsConstructor;
import thor.bridge_tournament.core.domain.BoardEntryResults;
import thor.bridge_tournament.core.domain.board.BoardEntry;
import thor.bridge_tournament.core.domain.board.PairSide;
import thor.bridge_tournament.core.domain.CurrentTournamentManager;
import thor.bridge_tournament.core.domain.TournamentScoring;
import thor.bridge_tournament.core.domain.tournament.PairWithResult;
import thor.bridge_tournament.core.domain.tournament.MasterPointsCalculator;
import thor.bridge_tournament.core.domain.tournament.Tournament;
import thor.bridge_tournament.core.domain.tournament.CountType;
import thor.bridge_tournament.core.exception.TournamentNotFoundException;
import thor.bridge_tournament.core.exception.TournamentParticipationException;
import thor.bridge_tournament.core.mapping.BoardEntryMapper;
import thor.bridge_tournament.core.mapping.TournamentMapper;
import thor.bridge_tournament.core.port.dto.tournament_result.PairTournamentResultDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentProtocolDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentResultsDto;
import thor.bridge_tournament.core.port.dto.tournament_result.PersonalTournamentResultsDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentReportDto;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentChoiceDto;
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.input.TournamentResultService;
import thor.bridge_tournament.core.port.output.repository.BoardEntryRepository;
import thor.bridge_tournament.core.port.output.repository.BoardRepository;
import thor.bridge_tournament.core.port.output.repository.PairRepository;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.Comparator;
import java.util.HashMap;
import java.util.stream.Collectors;

@AllArgsConstructor
public class TournamentResultServiceImpl implements TournamentResultService {
    private final CurrentTournamentManager currentTournamentManager;
    private final BoardEntryRepository boardEntryRepository;
    private final BoardRepository boardRepository;
    private final PairRepository pairRepository;
    private final TournamentScoring scoring;

    @Override
    public List<PairTournamentResultDto> getRanks(UUID userId) {
        return getResults(userId).ranks();
    }

    @Override
    public TournamentResultsDto getResults(UUID userId) {
        return results(getCurrentTournament(userId));
    }

    @Override
    public TournamentResultsDto getResults(UUID userId, UUID tournamentId) {
        return results(selectedTournamentForResults(userId, tournamentId));
    }

    private TournamentResultsDto results(Tournament tournament) {
        CountType countType = tournament.getCountType();
        Map<BoardEntry, Double> results = calculate(tournament, countType);
        return getResults(tournament, countType, results, results.isEmpty() ? List.of() : participants(tournament));
    }

    @Override
    public TournamentReportDto getReport(UUID userId, Optional<CountType> scoringOverride) {
        return createReport(getCurrentTournament(userId), scoringOverride);
    }

    @Override
    public TournamentReportDto getReport(UUID userId, UUID tournamentId, Optional<CountType> scoringOverride) {
        return createReport(selectedTournamentForResults(userId, tournamentId), scoringOverride);
    }

    private Tournament selectedTournamentForResults(UUID userId, UUID tournamentId) {
        Tournament tournament = currentTournamentManager.getSelected(userId, tournamentId, false);
        tournament.checkResultsAvailable(userId);
        return tournament;
    }

    @Override
    public List<TournamentChoiceDto> getTournamentChoices(UUID userId) {
        return currentTournamentManager.getChoices(userId);
    }

    private TournamentReportDto createReport(Tournament tournament, Optional<CountType> scoringOverride) {
        CountType countType = scoringOverride.orElseGet(tournament::getCountType);
        Map<BoardEntry, Double> calculated = calculate(tournament, countType);
        List<PairDto> participants = calculated.isEmpty() ? List.of() : participants(tournament);
        TournamentResultsDto results = getResults(tournament, countType, calculated, participants);
        Map<BoardEntryDto, Double> entries = entryDtos(calculated);
        List<PairDto> rankedPairs = results.ranks().stream().map(PairTournamentResultDto::pair).toList();
        List<BoardDto> playedBoards = entries.keySet().stream().map(BoardEntryDto::board).distinct().toList();
        return new TournamentReportDto(results, BoardEntryResults.tournamentProtocols(playedBoards, entries, countType.getFormatStandardName()),
                personalResults(results, entries, rankedPairs));
    }

    private TournamentResultsDto getResults(Tournament tournament, CountType countType, Map<BoardEntry, Double> results,
                                            List<PairDto> participants) {
        List<PairWithResult> tournamentResults = countType.createTournamentCalculator().calculate(results).stream()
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
                    countType.getFormatStandardName(),
                    masterPoints.getOrDefault(pair.pair().id(), 0)
            ));
            previousPoints = pair.result();
        }
        return new TournamentResultsDto(TournamentMapper.toDto(tournament, countType), extendedResults);
    }

    @Override
    public List<TournamentProtocolDto> getProtocols(UUID userId) {
        Tournament tournament = getCurrentTournament(userId);
        CountType countType = tournament.getCountType();
        List<BoardDto> boards = boardRepository.getBoardsForTournament(tournament.getUuid());
        return BoardEntryResults.tournamentProtocols(boards, entryDtos(calculate(tournament, countType)), countType.getFormatStandardName());
    }

    @Override
    public PersonalTournamentResultsDto getPersonalResults(UUID playerId) {
        Tournament tournament = currentTournamentManager.getByPlayerId(playerId);
        tournament.checkPersonalResultsAvailable();
        return personalResults(tournament, playerId);
    }

    @Override
    public PersonalTournamentResultsDto getPersonalResultsByTd(UUID tdId, UUID playerId) {
        Tournament tournament = currentTournamentManager.getByTd(tdId);
        tournament.checkDirector(tdId);
        return personalResults(tournament, playerId);
    }

    private PersonalTournamentResultsDto personalResults(Tournament tournament, UUID playerId) {
        List<PairDto> participants = participants(tournament);
        PairDto pair = participants.stream().filter(candidate -> candidate.firstPlayer().id().equals(playerId)
                || candidate.secondPlayer().id().equals(playerId)).findFirst()
                .orElseThrow(() -> new TournamentParticipationException(tournament.getUuid(), TournamentParticipationException.Reason.PAIR_REQUIRED));
        CountType countType = tournament.getCountType();
        Map<BoardEntry, Double> results = calculate(tournament, countType);
        return personalResults(getResults(tournament, countType, results, participants), entryDtos(results), List.of(pair)).getFirst();
    }

    private Map<BoardEntryDto, Double> entryDtos(Map<BoardEntry, Double> results) {
        return results.entrySet().stream().collect(Collectors.toMap(entry -> BoardEntryMapper.toDto(entry.getKey()), Map.Entry::getValue));
    }

    private List<PersonalTournamentResultsDto> personalResults(TournamentResultsDto results, Map<BoardEntryDto, Double> entries,
                                                              List<PairDto> selected) {
        Map<UUID, List<PersonalTournamentResultsDto.BoardResult>> rows = new HashMap<>();
        selected.forEach(pair -> rows.put(pair.id(), new ArrayList<>()));
        CountType countType = CountType.valueOf(results.tournament().countType());
        for (Map.Entry<BoardEntryDto, Double> value : entries.entrySet()) {
            BoardEntryDto entry = value.getKey();
            if (rows.containsKey(entry.ns().id())) {
                rows.get(entry.ns().id()).add(new PersonalTournamentResultsDto.BoardResult(entry, PairSide.NS, entry.ew(), value.getValue()));
            }
            if (rows.containsKey(entry.ew().id())) {
                double points = countType.opponentPoints(value.getValue());
                rows.get(entry.ew().id()).add(new PersonalTournamentResultsDto.BoardResult(entry, PairSide.EW, entry.ns(), points));
            }
        }
        rows.values().forEach(values -> values.sort(Comparator.comparingInt((PersonalTournamentResultsDto.BoardResult row) -> row.entry().board().number())
                .thenComparing(row -> row.entry().board().id()).thenComparing(row -> row.entry().id())));
        Map<UUID, PairTournamentResultDto> ranks = results.ranks().stream().collect(Collectors.toMap(rank -> rank.pair().id(), rank -> rank));
        return selected.stream().map(pair -> new PersonalTournamentResultsDto(results.tournament(), pair, rows.get(pair.id()), ranks.get(pair.id())))
                .toList();
    }

    private List<PairDto> participants(Tournament tournament) {
        return pairRepository.filterByIds(currentTournamentManager.getTournamentRepository().getAllPairs(tournament.getUuid()));
    }

    private Map<BoardEntry, Double> calculate(Tournament tournament, CountType countType) {
        List<BoardEntry> entries = boardEntryRepository.findByTournamentId(tournament.getUuid()).stream().map(BoardEntryMapper::fromDto).toList();
        return scoring.createCalculator(tournament.getUuid(), countType).calculate(entries);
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
