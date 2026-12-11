package thor.bridge_tournament.core;

import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import thor.bridge_tournament.core.domain.CurrentTournamentManager;
import thor.bridge_tournament.core.domain.board.PairSide;
import thor.bridge_tournament.core.domain.tournament.CountType;
import thor.bridge_tournament.core.domain.tournament.Tournament;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.domain.tournament.TournamentNode;
import thor.bridge_tournament.core.exception.TournamentAccessException;
import thor.bridge_tournament.core.exception.TournamentStateException;
import thor.bridge_tournament.core.exception.BoardEntryStateException;
import thor.bridge_tournament.core.exception.TournamentNotFoundException;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.dto.movement.PairMovementEntryDto;
import thor.bridge_tournament.core.port.output.TransactionalManager;
import thor.bridge_tournament.core.port.output.repository.MovementRepository;
import thor.bridge_tournament.core.port.output.repository.PairRepository;
import thor.bridge_tournament.core.port.output.repository.BoardRepository;
import thor.bridge_tournament.core.port.output.repository.BoardEntryRepository;
import thor.bridge_tournament.core.port.output.repository.TournamentNodeRepository;
import thor.bridge_tournament.core.port.output.repository.TournamentTeamRepository;
import thor.bridge_tournament.core.service.MovementServiceImpl;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

public class MovementCardByTdTests {
    private final UUID tdId = UUID.randomUUID();
    private final UUID tournamentId = UUID.randomUUID();
    private final PairDto ns = new PairDto(UUID.randomUUID(), user(), user());
    private final PairDto ew = new PairDto(UUID.randomUUID(), user(), user());
    private final CurrentTournamentManager current = mock(CurrentTournamentManager.class);
    private final TournamentNodeRepository nodes = mock(TournamentNodeRepository.class);
    private final MovementServiceImpl service = new MovementServiceImpl(current, nodes,
            mock(TransactionalManager.class), mock(MovementRepository.class),
            mock(PairRepository.class), mock(BoardRepository.class), mock(BoardEntryRepository.class), mock(TournamentTeamRepository.class));

    @ParameterizedTest
    @EnumSource(TournamentStatus.class)
    public void anEmptyScheduleHasNoCardsOrNextRound(TournamentStatus status) {
        UUID player = ns.firstPlayer().id();
        var tournament = new Tournament(tdId, null, null, "Свободная игра", tournamentId, Set.of(tdId), CountType.MP, status, false);
        when(current.getByPlayerId(player)).thenReturn(tournament);
        when(current.getByTd(tdId)).thenReturn(tournament);
        assertTrue(service.getMovementCard(player).isEmpty());
        assertTrue(service.getMovementCardByTd(tdId, player).isEmpty());
        if (status == TournamentStatus.CREATED) {
            assertThrows(TournamentStateException.class, () -> service.getMovementNextRound(player));
        } else {
            assertThrows(BoardEntryStateException.class, () -> service.getMovementNextRound(player));
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    public void usesDirectorsTournamentAndSelectedPlayersOpponentsRegardlessOfPlayersCurrentTournament(boolean northSouth) {
        UUID playerId = (northSouth ? ns : ew).secondPlayer().id();
        when(current.getByTd(tdId)).thenReturn(tournament(Set.of(tdId), tournamentId));
        when(current.getByPlayerId(playerId)).thenReturn(tournament(Set.of(tdId), UUID.randomUUID()));
        var otherOpponents = new PairDto(UUID.randomUUID(), user(), user());
        when(nodes.getAllMovementsForPlayer(playerId, tournamentId)).thenReturn(List.of(
                new TournamentNode(UUID.randomUUID(), tournamentId, 1, 2, List.of(1, 2), ns, ew),
                new TournamentNode(UUID.randomUUID(), tournamentId, 2, 3, List.of(3, 4),
                        northSouth ? otherOpponents : ew, northSouth ? ns : otherOpponents)));
        when(nodes.findScheduledRounds(tournamentId)).thenReturn(List.of(1, 2));

        List<PairMovementEntryDto> card = service.getMovementCardByTd(tdId, playerId);

        assertEquals(List.of(1, 2), card.stream().map(row -> row.round()).toList());
        assertEquals(List.of(2, 3), card.stream().map(row -> row.table()).toList());
        assertEquals(List.of(1, 2), card.getFirst().boards());
        assertEquals(List.of(3, 4), card.getLast().boards());
        assertEquals(northSouth ? ew : ns, card.getFirst().opponents());
        assertEquals(otherOpponents, card.getLast().opponents());
        assertEquals(northSouth ? PairSide.NS : PairSide.EW, card.getFirst().pairSide());
        assertEquals(northSouth ? PairSide.EW : PairSide.NS, card.getLast().pairSide());
        verify(current).getByTd(tdId);
        verify(current, never()).getByPlayerId(any());
        verify(nodes).getAllMovementsForPlayer(playerId, tournamentId);
    }

    @Test
    public void cardIncludesFirstMiddleAndLastRestRoundsFromWholeTournament() {
        UUID player = ns.firstPlayer().id();
        when(current.getByPlayerId(player)).thenReturn(tournament(Set.of(tdId), tournamentId));
        when(nodes.getAllMovementsForPlayer(player, tournamentId)).thenReturn(List.of(
                new TournamentNode(UUID.randomUUID(), tournamentId, 2, 1, List.of(1, 2), ns, ew),
                new TournamentNode(UUID.randomUUID(), tournamentId, 4, 2, List.of(3, 4), ns, ew)));
        when(nodes.findScheduledRounds(tournamentId)).thenReturn(List.of(1, 2, 3, 4, 5));
        List<PairMovementEntryDto> card = service.getMovementCard(player);
        assertEquals(List.of(1, 2, 3, 4, 5), card.stream().map(row -> row.round()).toList());
        assertEquals(List.of(1, 3, 5), card.stream().filter(row -> row.isRest()).map(row -> row.round()).toList());
        assertTrue(card.stream().filter(row -> row.isRest()).allMatch(row -> row.opponents() == null
                && row.table() == null && row.boards().isEmpty() && row.pairSide() == null));
        verify(nodes, times(1)).findScheduledRounds(tournamentId);
    }

    @Test
    public void staleDirectorPointerDoesNotAuthorizeAnotherUser() {
        when(current.getByTd(tdId)).thenReturn(tournament(Set.of(UUID.randomUUID()), tournamentId));
        assertThrows(TournamentAccessException.class, () -> service.getMovementCardByTd(tdId, ns.firstPlayer().id()));
        verifyNoInteractions(nodes);
    }

    @Test
    public void absenceOfDirectorsTournamentDoesNotFallBackToPlayerRole() {
        when(current.getByTd(tdId)).thenThrow(new TournamentNotFoundException(tdId));
        assertThrows(TournamentNotFoundException.class, () -> service.getMovementCardByTd(tdId, ns.firstPlayer().id()));
        verify(current, never()).getByPlayerId(any());
        verifyNoInteractions(nodes);
    }

    private Tournament tournament(Set<UUID> directors, UUID id) {
        return new Tournament(tdId, 4, 2, "Tournament", id, directors, CountType.MEDIAN_IMPS, TournamentStatus.STARTED, true);
    }

    private UserDto user() { return new UserDto(UUID.randomUUID(), null, "Имя", "Фамилия", 5d); }

}
