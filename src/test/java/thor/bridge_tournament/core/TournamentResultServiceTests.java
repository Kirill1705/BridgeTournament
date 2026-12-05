package thor.bridge_tournament.core;

import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import thor.bridge_tournament.core.domain.CurrentTournamentManager;
import thor.bridge_tournament.core.domain.TournamentScoring;
import thor.bridge_tournament.core.domain.settings.TournamentSettings;
import thor.bridge_tournament.core.domain.tournament.CountType;
import thor.bridge_tournament.core.domain.tournament.Tournament;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.exception.TournamentAccessException;
import thor.bridge_tournament.core.exception.TournamentNotFoundException;
import thor.bridge_tournament.core.exception.TournamentParticipationException;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.domain.board.BoardEntryStatus;
import thor.bridge_tournament.core.domain.board.PairSide;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.dto.tournament_result.PairTournamentResultDto;
import thor.bridge_tournament.core.port.dto.tournament_result.PersonalTournamentResultsDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentProtocolDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentReportDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentResultsDto;
import thor.bridge_tournament.core.port.output.repository.BoardEntryRepository;
import thor.bridge_tournament.core.port.output.repository.BoardRepository;
import thor.bridge_tournament.core.port.output.repository.PairRepository;
import thor.bridge_tournament.core.port.output.repository.TournamentRepository;
import thor.bridge_tournament.core.port.output.repository.TournamentSettingsRepository;
import thor.bridge_tournament.core.service.TournamentResultServiceImpl;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.Map;
import java.util.ArrayList;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

public class TournamentResultServiceTests {
    private final UUID playerId = UUID.randomUUID();
    private final UUID tournamentId = UUID.randomUUID();
    private final CurrentTournamentManager current = mock(CurrentTournamentManager.class);
    private final BoardEntryRepository entries = mock(BoardEntryRepository.class);
    private final BoardRepository boards = mock(BoardRepository.class);
    private final PairRepository pairs = mock(PairRepository.class);
    private final TournamentRepository tournaments = mock(TournamentRepository.class);
    private final TournamentSettingsRepository settings = mock(TournamentSettingsRepository.class);
    private final TournamentResultServiceImpl service = new TournamentResultServiceImpl(current, entries, boards, pairs,
            new TournamentScoring(settings));

    @BeforeEach
    public void repositories() {
        when(current.getTournamentRepository()).thenReturn(tournaments);
    }

    @ParameterizedTest
    @EnumSource(TournamentStatus.class)
    public void directorCanReadReportAndProtocolsInEveryStateWithoutPlayerRegistration(TournamentStatus status) {
        Tournament tournament = tournament("MP", status, Set.of(playerId));
        when(current.getByPlayerId(playerId)).thenThrow(new TournamentNotFoundException(playerId));
        when(current.getByTd(playerId)).thenReturn(tournament);
        when(entries.findByTournamentId(tournamentId)).thenReturn(List.of());
        when(boards.getBoardsForTournament(tournamentId)).thenReturn(List.of(new BoardDto(1, 1, "N", "NO_ONE")));
        TournamentResultsDto report = service.getResults(playerId);
        assertEquals(tournamentId, report.tournament().id());
        assertEquals(status, report.tournament().status());
        assertTrue(report.ranks().isEmpty());
        assertEquals(1, service.getProtocols(playerId).size());
        TournamentReportDto combined = service.getReport(playerId, Optional.empty());
        assertEquals(status, combined.results().tournament().status());
        assertTrue(combined.personalResults().isEmpty());
        assertTrue(combined.protocols().isEmpty());
    }

    @Test
    public void staleDirectorPointerDoesNotBypassSelectedTournamentsReadRestriction() {
        when(current.getByPlayerId(playerId)).thenThrow(new TournamentNotFoundException(playerId));
        when(current.getByTd(playerId)).thenReturn(tournament("IMP", TournamentStatus.STARTED, Set.of(UUID.randomUUID())));
        assertThrows(TournamentAccessException.class, () -> service.getProtocols(playerId));
        assertThrows(TournamentAccessException.class, () -> service.getResults(playerId));
        assertThrows(TournamentAccessException.class, () -> service.getReport(playerId, Optional.of(CountType.MP)));
        verifyNoInteractions(entries, boards);
    }

    @ParameterizedTest
    @EnumSource(value = TournamentStatus.class, names = {"CREATED", "STARTED"})
    public void reportRemainsUnavailableToPlayersBeforePublicationRegardlessOfScoring(TournamentStatus status) {
        when(current.getByPlayerId(playerId)).thenReturn(tournament("IMP", status, Set.of()));
        assertThrows(TournamentAccessException.class, () -> service.getReport(playerId, Optional.empty()));
        assertThrows(TournamentAccessException.class, () -> service.getReport(playerId, Optional.of(CountType.MP)));
        verifyNoInteractions(entries, boards, pairs);
    }

    @ParameterizedTest
    @CsvSource({"IMP,IMP,PRELIMINARY_RESULTS", "IMP,MP,FINISHED", "MP,IMP,FINISHED", "MP,MP,PRELIMINARY_RESULTS"})
    public void reportUsesOneBulkReadAndConsistentScoringAcrossItsPages(String nativeType, String countType, TournamentStatus status) {
        var own = new PairDto(UUID.randomUUID(), profile(), new UserDto(playerId, null, "Иван", "Иванов", 5d));
        PairDto opponent = pair();
        var referenceNs = new PairDto(UUID.randomUUID(), profile(), own.secondPlayer());
        PairDto referenceEw = pair();
        // The reference pairs have left the tournament; their recorded results must remain navigable.
        List<PairDto> participants = List.of(own, opponent);
        List<UUID> ids = participants.stream().map(PairDto::id).toList();
        when(current.getByPlayerId(playerId)).thenReturn(tournament(nativeType, status, Set.of()));
        when(tournaments.getAllPairs(tournamentId)).thenReturn(ids);
        when(pairs.filterByIds(ids)).thenReturn(participants);
        var records = new ArrayList<BoardEntryDto>();
        for (int number : List.of(3, 1)) {
            var board = new BoardDto(number + 100, number, "N", "-");
            PairDto ns = number == 1 ? own : opponent;
            PairDto ew = number == 1 ? opponent : own;
            records.add(new BoardEntryDto(UUID.randomUUID(), board, ns, ew, ns.firstPlayer(), "4S", "N", "cK", 0, 420));
            records.add(new BoardEntryDto(UUID.randomUUID(), board, referenceNs, referenceEw, referenceNs.firstPlayer(), "pass", null, null, 0, 0));
        }
        records.add(new BoardEntryDto(UUID.randomUUID(), new BoardDto(102, 2, "N", "-"), own, opponent, own.firstPlayer(),
                "7NT", "N", "cK", 0, 1520, BoardEntryStatus.DRAFT, 1));
        when(entries.findByTournamentId(tournamentId)).thenReturn(records);

        Optional<CountType> selection = nativeType.equals(countType) ? Optional.empty() : Optional.of(CountType.fromStandardName(countType));
        TournamentReportDto report = service.getReport(playerId, selection);
        assertEquals(CountType.fromStandardName(countType).name(), report.results().tournament().countType());
        assertEquals(4, report.results().ranks().size());
        assertEquals(4, report.personalResults().size());
        assertEquals(List.of(1, 3), report.protocols().stream().map(protocol -> protocol.board().number()).toList());
        assertTrue(report.protocols().stream().allMatch(protocol -> protocol.protocol().size() == 2 && protocol.countType().equals(countType)));
        PersonalTournamentResultsDto personal = report.personalResults().stream().filter(page -> page.pair().equals(own)).findFirst().orElseThrow();
        assertEquals(List.of(1, 3), personal.boards().stream().map(row -> row.entry().board().number()).toList());
        assertEquals(countType.equals("MP") ? List.of(100d, 0d) : List.of(5d, -5d),
                personal.boards().stream().map(row -> row.duplicatePoints()).toList());
        assertEquals(report.results().ranks().stream().filter(rank -> rank.pair().equals(own)).findFirst().orElseThrow(), personal.result());
        verify(current).getByPlayerId(playerId);
        verify(entries).findByTournamentId(tournamentId);
        verify(tournaments).getAllPairs(tournamentId);
        verify(pairs).filterByIds(ids);
        verifyNoMoreInteractions(entries, tournaments, pairs);
        verifyNoInteractions(boards);

        UUID directorId = UUID.randomUUID();
        when(current.getByPlayerId(directorId)).thenThrow(new TournamentNotFoundException(directorId));
        when(current.getByTd(directorId)).thenReturn(tournament(countType, TournamentStatus.STARTED, Set.of(directorId)));
        // A director who is not in either pair can still open every personal page.
        when(entries.findByTournamentId(tournamentId)).thenReturn(List.of(records.get(1)));
        TournamentReportDto directorsReport = service.getReport(directorId, Optional.empty());
        assertEquals(2, directorsReport.results().ranks().size());
        assertEquals(1, directorsReport.protocols().size());
        assertEquals(2, directorsReport.personalResults().size());
    }

    @Test
    public void impOverrideForMpTournamentUsesItsStoredTrimAndKeepsAllRows() {
        Tournament tournament = tournament("MP");
        when(current.getByPlayerId(playerId)).thenReturn(tournament);
        List<BoardEntryDto> records = IntStream.range(0, 5)
                .mapToObj(index -> entry(pair(), pair(), index == 0 ? "7NT" : "pass")).toList();
        when(entries.findByTournamentId(tournamentId)).thenReturn(records);
        Optional<CountType> imps = Optional.of(CountType.MEDIAN_IMPS);
        TournamentReportDto withDefault = service.getReport(playerId, imps);
        when(settings.find(tournamentId, TournamentSettings.IMP_TRIM)).thenReturn(Optional.of(0.2));
        TournamentReportDto trimmed = service.getReport(playerId, imps);
        Map<BoardEntryDto, Double> protocol = trimmed.protocols().getFirst().protocol();
        assertEquals(5, protocol.size());
        assertEquals(4L, protocol.values().stream().filter(points -> points == 0).count());
        assertTrue(withDefault.protocols().getFirst().protocol().values().stream().noneMatch(points -> points == 0));
        assertEquals(17d, protocol.values().stream().max(Double::compareTo).orElseThrow());
        assertEquals(17d, trimmed.results().ranks().getFirst().points());
        assertEquals(-17d, trimmed.results().ranks().getLast().points());
        assertEquals(CountType.MP.name(), service.getReport(playerId, Optional.empty()).results().tournament().countType());
        verify(settings, times(2)).find(tournamentId, TournamentSettings.IMP_TRIM);
    }

    @ParameterizedTest
    @EnumSource(TournamentStatus.class)
    public void personalResultsArePublishedForPlayersButAlwaysAvailableToTheActualDirector(TournamentStatus status) {
        var pair = new PairDto(UUID.randomUUID(), new UserDto(playerId, null, "Иван", "Иванов", 5d), profile());
        when(current.getByPlayerId(playerId)).thenReturn(tournament("MP", status, Set.of(playerId)));
        when(current.getByTd(playerId)).thenReturn(tournament("MP", status, Set.of(playerId)));
        when(tournaments.getAllPairs(tournamentId)).thenReturn(List.of(pair.id()));
        when(pairs.filterByIds(List.of(pair.id()))).thenReturn(List.of(pair));
        if (status == TournamentStatus.PRELIMINARY_RESULTS || status == TournamentStatus.FINISHED) assertTrue(service.getPersonalResults(playerId).boards().isEmpty());
        else assertThrows(TournamentAccessException.class, () -> service.getPersonalResults(playerId));
        PersonalTournamentResultsDto report = service.getPersonalResultsByTd(playerId, pair.secondPlayer().id());
        assertEquals(pair, report.pair());
        assertTrue(report.boards().isEmpty());
        assertNull(report.result());
        assertThrows(TournamentParticipationException.class, () -> service.getPersonalResultsByTd(playerId, UUID.randomUUID()));
        when(current.getByTd(playerId)).thenReturn(tournament("MP", status, Set.of(UUID.randomUUID())));
        assertThrows(TournamentAccessException.class, () -> service.getPersonalResultsByTd(playerId, pair.firstPlayer().id()));
        verify(current, never()).getByPlayerId(pair.secondPlayer().id());
    }

    @ParameterizedTest
    @ValueSource(strings = {"IMP", "MP"})
    public void personalResultsUseBothAxesExcludeDraftsAndShareTheRankCalculationWithoutExtraReads(String countType) {
        var own = new PairDto(UUID.randomUUID(), new UserDto(playerId, null, "Иван", "Иванов", 5d), profile());
        PairDto opponent = pair();
        PairDto referenceNs = pair();
        PairDto referenceEw = pair();
        List<PairDto> participants = List.of(own, opponent, referenceNs, referenceEw);
        List<UUID> ids = participants.stream().map(PairDto::id).toList();
        when(current.getByPlayerId(playerId)).thenReturn(tournament(countType));
        when(tournaments.getAllPairs(tournamentId)).thenReturn(ids);
        when(pairs.filterByIds(ids)).thenReturn(participants);
        var records = new ArrayList<BoardEntryDto>();
        for (int number : List.of(3, 1)) {
            var board = new BoardDto(number, number, "N", "-");
            PairDto ns = number == 1 ? own : opponent;
            PairDto ew = number == 1 ? opponent : own;
            records.add(new BoardEntryDto(UUID.randomUUID(), board, ns, ew, ns.firstPlayer(), "4S", "N", "cK", 0, 420));
            records.add(new BoardEntryDto(UUID.randomUUID(), board, referenceNs, referenceEw, referenceNs.firstPlayer(), "pass", null, null, 0, 0));
        }
        records.add(new BoardEntryDto(UUID.randomUUID(), new BoardDto(2, 2, "N", "-"), own, opponent, own.firstPlayer(),
                "7NT", "N", "cK", 0, 1520, BoardEntryStatus.DRAFT, 1));
        when(entries.findByTournamentId(tournamentId)).thenReturn(records);
        PersonalTournamentResultsDto report = service.getPersonalResults(playerId);
        assertEquals(List.of(1, 3), report.boards().stream().map(row -> row.entry().board().number()).toList());
        assertEquals(List.of(PairSide.NS, PairSide.EW), report.boards().stream().map(row -> row.side()).toList());
        assertTrue(report.boards().stream().allMatch(row -> row.opponents().equals(opponent)));
        assertEquals(countType.equals("MP") ? List.of(100d, 0d) : List.of(5d, -5d),
                report.boards().stream().map(row -> row.duplicatePoints()).toList());
        assertEquals(countType.equals("MP") ? 50d : 0d, report.result().points());
        assertEquals(2, report.result().rank());
        verify(entries).findByTournamentId(tournamentId);
        verify(tournaments).getAllPairs(tournamentId);
        verify(pairs).filterByIds(ids);
        verifyNoMoreInteractions(entries, tournaments, pairs);
        verifyNoInteractions(boards);
    }

    @ParameterizedTest
    @ValueSource(strings = {"IMP", "MP"})
    public void protocolsUseBulkReadsKeepEmptyBoardsAndSortByNumberThenId(String countType) {
        when(current.getByPlayerId(playerId)).thenReturn(tournament(countType));
        var played = new BoardDto(107, 7, "N", "NO_ONE");
        var unplayed = new BoardDto(109, 2, "E", "NS");
        var sameNumber = new BoardDto(110, 7, "S", "EW");
        BoardEntryDto entry = entry(pair(), pair(), "4S");
        when(boards.getBoardsForTournament(tournamentId)).thenReturn(List.of(sameNumber, played, unplayed));
        when(entries.findByTournamentId(tournamentId)).thenReturn(List.of(entry));
        List<TournamentProtocolDto> result = service.getProtocols(playerId);
        assertEquals(List.of(unplayed, played, sameNumber), result.stream().map(protocol -> protocol.board()).toList());
        assertTrue(result.getFirst().protocol().isEmpty());
        assertTrue(result.getLast().protocol().isEmpty());
        assertEquals(Map.of(entry.id(), countType.equals("MP") ? 50d : 0d), result.get(1).protocol().entrySet().stream()
                .collect(java.util.stream.Collectors.toMap(value -> value.getKey().id(), Map.Entry::getValue)));
        assertTrue(result.stream().allMatch(protocol -> protocol.countType().equals(countType)));
        verify(current, times(1)).getByPlayerId(playerId);
        verify(boards, times(1)).getBoardsForTournament(tournamentId);
        verify(entries, times(1)).findByTournamentId(tournamentId);
        verify(entries, never()).findByBoardId(anyInt());
        verifyNoMoreInteractions(boards, entries);
    }

    @Test
    public void mpOrdersHigherScoresFirstAndUsesCompetitionRanksForTies() {
        PairDto high = pair();
        PairDto equalHigh = pair();
        PairDto low = pair();
        PairDto other1 = pair();
        PairDto other2 = pair();
        PairDto other3 = pair();
        when(current.getByPlayerId(playerId)).thenReturn(tournament("MP"));
        when(entries.findByTournamentId(tournamentId)).thenReturn(List.of(
                entry(low, other1, "1C"), entry(high, other2, "4S"), entry(equalHigh, other3, "4S")));
        List<PairTournamentResultDto> result = service.getRanks(playerId);
        assertEquals(List.of(100d, 75d, 75d, 25d, 25d, 0d),
                result.stream().map(rank -> rank.points()).toList());
        assertEquals(List.of(1, 2, 2, 4, 4, 6), result.stream().map(rank -> rank.rank()).toList());
        assertEquals(other1, result.getFirst().pair());
        assertEquals(low, result.getLast().pair());
    }

    @ParameterizedTest
    @ValueSource(strings = {"IMP", "MP"})
    public void masterPointsUseAllRegisteredPairsWithOneBulkLoadEvenWhenOnlyTwoHavePlayed(String countType) {
        List<PairDto> participants = workbookPairs();
        when(current.getByPlayerId(playerId)).thenReturn(new Tournament(UUID.randomUUID(), 18, 4, "Tournament", tournamentId,
                Set.of(), CountType.fromStandardName(countType), TournamentStatus.FINISHED, true));
        List<UUID> ids = participants.stream().map(PairDto::id).toList();
        when(tournaments.getAllPairs(tournamentId)).thenReturn(ids);
        when(pairs.filterByIds(ids)).thenReturn(participants);
        when(entries.findByTournamentId(tournamentId)).thenReturn(List.of(entry(participants.get(0), participants.get(1), "4S")));

        TournamentResultsDto result = service.getResults(playerId);

        assertEquals(2, result.ranks().size());
        assertTrue(result.ranks().stream().allMatch(rank -> rank.rank() == 1 && rank.masterPoints() == 3));
        verify(tournaments).getAllPairs(tournamentId);
        verify(pairs).filterByIds(ids);
        verify(entries).findByTournamentId(tournamentId);
        verifyNoMoreInteractions(tournaments, pairs, entries);
        verifyNoInteractions(boards);
    }

    @ParameterizedTest
    @ValueSource(strings = {"IMP", "MP"})
    public void missingBoardCountUsesDistinctPlayedNumbersInsteadOfEntryCountOrHighestBoardNumber(String countType) {
        List<PairDto> participants = workbookPairs();
        when(current.getByPlayerId(playerId)).thenReturn(new Tournament(UUID.randomUUID(), null, null, "Tournament", tournamentId,
                Set.of(), CountType.fromStandardName(countType), TournamentStatus.FINISHED, false));
        List<UUID> ids = participants.stream().map(PairDto::id).toList();
        when(tournaments.getAllPairs(tournamentId)).thenReturn(ids);
        when(pairs.filterByIds(ids)).thenReturn(participants);
        var records = new ArrayList<BoardEntryDto>();
        for (int number = 50; number < 68; number++) {
            var board = new BoardDto(1000 + number, number, "N", "NO_ONE");
            for (int match = 0; match < 2; match++) {
                PairDto ns = participants.get(match * 2);
                PairDto ew = participants.get(match * 2 + 1);
                records.add(new BoardEntryDto(UUID.randomUUID(), board, ns, ew, ns.firstPlayer(), "pass", null, null, 0, 0));
            }
        }
        when(entries.findByTournamentId(tournamentId)).thenReturn(records);

        TournamentResultsDto result = service.getResults(playerId);

        assertEquals(4, result.ranks().size());
        assertTrue(result.ranks().stream().allMatch(rank -> rank.rank() == 1 && rank.masterPoints() == 2));
        verifyNoInteractions(boards);
    }

    private List<PairDto> workbookPairs() {
        List<Double> categories = List.of(5d, 4d, 5d, 5d, 2d, 3d, 5d, 5d, 5d, 5d, 5d, 2.5);
        return IntStream.range(0, categories.size()).mapToObj(index -> new PairDto(UUID.randomUUID(),
                new UserDto(UUID.randomUUID(), null, "Имя", "Фамилия", categories.get(index)),
                new UserDto(UUID.randomUUID(), null, "Имя", "Фамилия", categories.get(index)))).toList();
    }

    private Tournament tournament(String countType) {
        return tournament(countType, TournamentStatus.PRELIMINARY_RESULTS, Set.of());
    }

    private Tournament tournament(String countType, TournamentStatus status, Set<UUID> directors) {
        return new Tournament(UUID.randomUUID(), 8, 4, "Tournament", tournamentId, directors,
                CountType.fromStandardName(countType), status, true);
    }

    private PairDto pair() {
        return new PairDto(UUID.randomUUID(), profile(), profile());
    }

    private UserDto profile() {
        return new UserDto(UUID.randomUUID(), "player", "Имя", "Фамилия", 5d);
    }

    private BoardEntryDto entry(PairDto ns, PairDto ew, String contract) {
        return new BoardEntryDto(UUID.randomUUID(), new BoardDto(107, 7, "N", "NO_ONE"), ns, ew,
                ns.firstPlayer(), contract, "N", null, 0, 0);
    }
}
