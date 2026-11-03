package thor.bridge_tournament.core;

import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import thor.bridge_tournament.core.domain.CurrentTournamentManager;
import thor.bridge_tournament.core.domain.tournament.CountType;
import thor.bridge_tournament.core.domain.tournament.Tournament;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.exception.TournamentNotFoundException;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.domain.board.BoardEntryStatus;
import thor.bridge_tournament.core.domain.board.PairSide;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.output.repository.BoardEntryRepository;
import thor.bridge_tournament.core.port.output.repository.BoardRepository;
import thor.bridge_tournament.core.port.output.repository.PairRepository;
import thor.bridge_tournament.core.port.output.repository.TournamentRepository;
import thor.bridge_tournament.core.service.TournamentResultServiceImpl;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.Map;
import java.util.ArrayList;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TournamentResultServiceTests {
    private final UUID playerId = UUID.randomUUID();
    private final UUID tournamentId = UUID.randomUUID();
    private final CurrentTournamentManager current = mock(CurrentTournamentManager.class);
    private final BoardEntryRepository entries = mock(BoardEntryRepository.class);
    private final BoardRepository boards = mock(BoardRepository.class);
    private final PairRepository pairs = mock(PairRepository.class);
    private final TournamentRepository tournaments = mock(TournamentRepository.class);
    private final TournamentResultServiceImpl service = new TournamentResultServiceImpl(current, entries, boards, pairs);

    @BeforeEach
    void repositories() {
        when(current.getTournamentRepository()).thenReturn(tournaments);
    }

    @ParameterizedTest
    @EnumSource(TournamentStatus.class)
    void directorCanReadReportAndProtocolsInEveryStateWithoutPlayerRegistration(TournamentStatus status) {
        var tournament = tournament("MP", status, Set.of(playerId));
        when(current.getByPlayerId(playerId)).thenThrow(new TournamentNotFoundException(playerId));
        when(current.getByTd(playerId)).thenReturn(tournament);
        when(entries.findByTournamentId(tournamentId)).thenReturn(List.of());
        when(boards.getBoardsForTournament(tournamentId)).thenReturn(List.of(new BoardDto(1, 1, "N", "NO_ONE")));
        var report = service.getResults(playerId);
        assertEquals(tournamentId, report.tournament().id());
        assertEquals(status, report.tournament().status());
        assertTrue(report.ranks().isEmpty());
        assertEquals(1, service.getProtocols(playerId).size());
    }

    @Test
    void staleDirectorPointerDoesNotBypassSelectedTournamentsReadRestriction() {
        when(current.getByPlayerId(playerId)).thenThrow(new TournamentNotFoundException(playerId));
        when(current.getByTd(playerId)).thenReturn(tournament("IMP", TournamentStatus.STARTED, Set.of(UUID.randomUUID())));
        assertThrows(DomainValidationException.class, () -> service.getProtocols(playerId));
        assertThrows(DomainValidationException.class, () -> service.getResults(playerId));
        verifyNoInteractions(entries, boards);
    }

    @ParameterizedTest
    @EnumSource(TournamentStatus.class)
    void personalResultsArePublishedForPlayersButAlwaysAvailableToTheActualDirector(TournamentStatus status) {
        var pair = new PairDto(UUID.randomUUID(), new UserDto(playerId, null, "Иван", "Иванов", 5d), profile());
        when(current.getByPlayerId(playerId)).thenReturn(tournament("MP", status, Set.of(playerId)));
        when(current.getByTd(playerId)).thenReturn(tournament("MP", status, Set.of(playerId)));
        when(tournaments.getAllPairs(tournamentId)).thenReturn(List.of(pair.id()));
        when(pairs.filterByIds(List.of(pair.id()))).thenReturn(List.of(pair));
        if (status == TournamentStatus.PRELIMINARY_RESULTS || status == TournamentStatus.FINISHED) assertTrue(service.getPersonalResults(playerId).boards().isEmpty());
        else assertThrows(DomainValidationException.class, () -> service.getPersonalResults(playerId));
        var report = service.getPersonalResultsByTd(playerId, pair.secondPlayer().id());
        assertEquals(pair, report.pair());
        assertTrue(report.boards().isEmpty());
        assertNull(report.result());
        assertThrows(DomainValidationException.class, () -> service.getPersonalResultsByTd(playerId, UUID.randomUUID()));
        when(current.getByTd(playerId)).thenReturn(tournament("MP", status, Set.of(UUID.randomUUID())));
        assertThrows(DomainValidationException.class, () -> service.getPersonalResultsByTd(playerId, pair.firstPlayer().id()));
        verify(current, never()).getByPlayerId(pair.secondPlayer().id());
    }

    @ParameterizedTest
    @ValueSource(strings = {"IMP", "MP"})
    void personalResultsUseBothAxesExcludeDraftsAndShareTheRankCalculationWithoutExtraReads(String countType) {
        var own = new PairDto(UUID.randomUUID(), new UserDto(playerId, null, "Иван", "Иванов", 5d), profile());
        var opponent = pair();
        var referenceNs = pair();
        var referenceEw = pair();
        var participants = List.of(own, opponent, referenceNs, referenceEw);
        var ids = participants.stream().map(PairDto::id).toList();
        when(current.getByPlayerId(playerId)).thenReturn(tournament(countType));
        when(tournaments.getAllPairs(tournamentId)).thenReturn(ids);
        when(pairs.filterByIds(ids)).thenReturn(participants);
        var records = new ArrayList<BoardEntryDto>();
        for (int number : List.of(3, 1)) {
            var board = new BoardDto(number, number, "N", "-");
            var ns = number == 1 ? own : opponent;
            var ew = number == 1 ? opponent : own;
            records.add(new BoardEntryDto(UUID.randomUUID(), board, ns, ew, ns.firstPlayer(), "4S", "N", "cK", 0, 420));
            records.add(new BoardEntryDto(UUID.randomUUID(), board, referenceNs, referenceEw, referenceNs.firstPlayer(), "pass", null, null, 0, 0));
        }
        records.add(new BoardEntryDto(UUID.randomUUID(), new BoardDto(2, 2, "N", "-"), own, opponent, own.firstPlayer(),
                "7NT", "N", "cK", 0, 1520, BoardEntryStatus.DRAFT, 1));
        when(entries.findByTournamentId(tournamentId)).thenReturn(records);
        var report = service.getPersonalResults(playerId);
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
    void protocolsUseBulkReadsKeepEmptyBoardsAndSortByNumberThenId(String countType) {
        when(current.getByPlayerId(playerId)).thenReturn(tournament(countType));
        var played = new BoardDto(107, 7, "N", "NO_ONE");
        var unplayed = new BoardDto(109, 2, "E", "NS");
        var sameNumber = new BoardDto(110, 7, "S", "EW");
        var entry = entry(pair(), pair(), "4S");
        when(boards.getBoardsForTournament(tournamentId)).thenReturn(List.of(sameNumber, played, unplayed));
        when(entries.findByTournamentId(tournamentId)).thenReturn(List.of(entry));
        var result = service.getProtocols(playerId);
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
    void mpOrdersHigherScoresFirstAndUsesCompetitionRanksForTies() {
        var high = pair();
        var equalHigh = pair();
        var low = pair();
        var other1 = pair();
        var other2 = pair();
        var other3 = pair();
        when(current.getByPlayerId(playerId)).thenReturn(tournament("MP"));
        when(entries.findByTournamentId(tournamentId)).thenReturn(List.of(
                entry(low, other1, "1C"), entry(high, other2, "4S"), entry(equalHigh, other3, "4S")));
        var result = service.getRanks(playerId);
        assertEquals(List.of(100d, 75d, 75d, 25d, 25d, 0d),
                result.stream().map(rank -> rank.points()).toList());
        assertEquals(List.of(1, 2, 2, 4, 4, 6), result.stream().map(rank -> rank.rank()).toList());
        assertEquals(other1, result.getFirst().pair());
        assertEquals(low, result.getLast().pair());
    }

    @ParameterizedTest
    @ValueSource(strings = {"IMP", "MP"})
    void masterPointsUseAllRegisteredPairsWithOneBulkLoadEvenWhenOnlyTwoHavePlayed(String countType) {
        var participants = workbookPairs();
        when(current.getByPlayerId(playerId)).thenReturn(new Tournament(UUID.randomUUID(), 18, 4, "Tournament", tournamentId,
                Set.of(), CountType.fromStandardName(countType), TournamentStatus.FINISHED, true));
        var ids = participants.stream().map(PairDto::id).toList();
        when(tournaments.getAllPairs(tournamentId)).thenReturn(ids);
        when(pairs.filterByIds(ids)).thenReturn(participants);
        when(entries.findByTournamentId(tournamentId)).thenReturn(List.of(entry(participants.get(0), participants.get(1), "4S")));

        var result = service.getResults(playerId);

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
    void missingBoardCountUsesDistinctPlayedNumbersInsteadOfEntryCountOrHighestBoardNumber(String countType) {
        var participants = workbookPairs();
        when(current.getByPlayerId(playerId)).thenReturn(new Tournament(UUID.randomUUID(), null, null, "Tournament", tournamentId,
                Set.of(), CountType.fromStandardName(countType), TournamentStatus.FINISHED, false));
        var ids = participants.stream().map(PairDto::id).toList();
        when(tournaments.getAllPairs(tournamentId)).thenReturn(ids);
        when(pairs.filterByIds(ids)).thenReturn(participants);
        var records = new ArrayList<BoardEntryDto>();
        for (int number = 50; number < 68; number++) {
            var board = new BoardDto(1000 + number, number, "N", "NO_ONE");
            for (int match = 0; match < 2; match++) {
                var ns = participants.get(match * 2);
                var ew = participants.get(match * 2 + 1);
                records.add(new BoardEntryDto(UUID.randomUUID(), board, ns, ew, ns.firstPlayer(), "pass", null, null, 0, 0));
            }
        }
        when(entries.findByTournamentId(tournamentId)).thenReturn(records);

        var result = service.getResults(playerId);

        assertEquals(4, result.ranks().size());
        assertTrue(result.ranks().stream().allMatch(rank -> rank.rank() == 1 && rank.masterPoints() == 2));
        verifyNoInteractions(boards);
    }

    private List<PairDto> workbookPairs() {
        var categories = List.of(5d, 4d, 5d, 5d, 2d, 3d, 5d, 5d, 5d, 5d, 5d, 2.5);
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
