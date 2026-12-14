package thor.bridge_tournament.core;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import thor.bridge_tournament.core.domain.CurrentTournamentManager;
import thor.bridge_tournament.core.domain.board.BoardEntryStatus;
import thor.bridge_tournament.core.domain.tournament.TournamentNode;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.exception.TournamentAccessException;
import thor.bridge_tournament.core.exception.TournamentNotFoundException;
import thor.bridge_tournament.core.exception.TournamentSelectionChangedException;
import thor.bridge_tournament.core.exception.ResourceNotFoundException;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentProtocolDto;
import thor.bridge_tournament.core.port.dto.tournament_result.BoardViewDto;
import thor.bridge_tournament.core.port.dto.tournament_result.BoardViewDto.UnplayedBoard;
import thor.bridge_tournament.core.port.output.TransactionalManager;
import thor.bridge_tournament.core.port.output.repository.BoardEntryRepository;
import thor.bridge_tournament.core.port.output.repository.BoardRepository;
import thor.bridge_tournament.core.port.input.TournamentTeamService;
import thor.bridge_tournament.core.port.output.repository.CurrentTournamentRepository;
import thor.bridge_tournament.core.port.output.repository.TournamentNodeRepository;
import thor.bridge_tournament.core.port.output.repository.TournamentRepository;
import thor.bridge_tournament.core.service.BoardProtocolServiceImpl;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

public class BoardProtocolServiceTests {
    private final UUID player = UUID.randomUUID();
    private final UUID director = UUID.randomUUID();
    private final UUID tournament = UUID.randomUUID();
    private final UUID otherTournament = UUID.randomUUID();
    private final BoardDto board = new BoardDto(41, 7, "N", "-");
    private final CurrentTournamentRepository bindings = mock(CurrentTournamentRepository.class);
    private final TournamentRepository tournaments = mock(TournamentRepository.class);
    private final BoardRepository boards = mock(BoardRepository.class);
    private final BoardEntryRepository entries = mock(BoardEntryRepository.class);
    private final TournamentNodeRepository nodes = mock(TournamentNodeRepository.class);
    private final TransactionalManager transactions = mock(TransactionalManager.class);
    private final BoardProtocolServiceImpl service = new BoardProtocolServiceImpl(new CurrentTournamentManager(null, bindings, tournaments),
            boards, entries, nodes, transactions,
            new thor.bridge_tournament.core.domain.TournamentScoring(
                    mock(thor.bridge_tournament.core.port.output.repository.TournamentSettingsRepository.class)),
            mock(TournamentTeamService.class));

    @BeforeEach
    public void fixtures() {
        when(transactions.executeTransactional(any(Supplier.class))).thenAnswer(call -> call.<Supplier<?>>getArgument(0).get());
        when(boards.getById(board.id())).thenReturn(Optional.of(board));
        when(boards.getTournamentIds(board.id())).thenReturn(List.of(tournament));
        when(boards.findByTournament(tournament, board.number())).thenReturn(Optional.of(board));
        when(bindings.getTournamentIdByPlayer(player)).thenReturn(Optional.of(tournament));
        when(tournaments.getById(tournament)).thenReturn(tournament(tournament, TournamentStatus.STARTED));
        when(tournaments.getAllPlayerIds(tournament)).thenReturn(List.of(player));
    }

    @ParameterizedTest
    @EnumSource(value = TournamentStatus.class, names = "FINISHED", mode = EnumSource.Mode.EXCLUDE)
    public void unfinishedTournamentPreventsBothLookupModesUntilPlayerHasPlayed(TournamentStatus status) {
        when(tournaments.getById(tournament)).thenReturn(tournament(tournament, status));
        assertThrows(TournamentAccessException.class, () -> service.getByIdAsPlayer(player, board.id()));
        assertThrows(TournamentAccessException.class, () -> service.getByNumber(player, board.number()));
        verifyNoInteractions(entries);
    }

    @Test
    public void aRecordedGameUnlocksViewWhileOnlyApprovedRowsAppearInTheProtocol() {
        UUID nodeId = UUID.randomUUID();
        BoardEntryDto pending = entry(board, BoardEntryStatus.DRAFT);
        BoardEntryDto approved = entry(board, BoardEntryStatus.APPROVED);
        when(nodes.findNode(player, tournament, board.number())).thenReturn(Optional.of(
                new TournamentNode(nodeId, tournament, 1, 1, List.of(board.number()), null, null)));
        when(entries.findByMeeting(nodeId, board.id())).thenReturn(Optional.of(pending));
        when(entries.findByTournamentId(tournament)).thenReturn(List.of(pending, approved,
                entry(new BoardDto(42, 8, "E", "ALL"), BoardEntryStatus.APPROVED)));

        TournamentProtocolDto protocol = service.getByNumber(player, board.number());
        assertEquals(board, protocol.board());
        assertEquals("MP", protocol.countType());
        assertEquals(List.of(approved.id()), protocol.protocol().keySet().stream().map(BoardEntryDto::id).toList());
        assertEquals(50d, protocol.protocol().values().iterator().next());
        assertEquals(protocol, service.getById(player, board.id()));
    }

    @Test
    public void finishedTournamentAllowsThePlayerToOpenAnUnplayedBoard() {
        when(tournaments.getById(tournament)).thenReturn(tournament(tournament, TournamentStatus.FINISHED));
        assertEquals(board, service.getByNumber(player, board.number()).board());
        assertEquals(board, service.getById(player, board.id()).board());
        verifyNoInteractions(nodes);
    }

    @Test
    public void spectatorDirectorAndGuestCanUseIdWhileNumberRequiresAPlayerBinding() {
        when(bindings.getTournamentIdByTd(director)).thenReturn(Optional.of(tournament));
        assertEquals(board, service.getById(director, board.id()).board());
        assertEquals(board, service.getById(null, board.id()).board());
        assertThrows(TournamentNotFoundException.class, () -> service.getByNumber(director, board.number()));
        assertEquals(board, service.getByNumberAsDirector(director, board.number()).board());
        verifyNoInteractions(nodes);
    }

    @Test
    public void directorLookupUsesTheDirectorBindingAndDoesNotRequireTheActorToHavePlayed() {
        when(bindings.getTournamentIdByTd(director)).thenReturn(Optional.of(tournament));
        when(bindings.getTournamentIdByPlayer(director)).thenReturn(Optional.of(otherTournament));
        when(tournaments.getAllPlayerIds(tournament)).thenReturn(List.of(director));

        assertEquals(board, service.getByNumberAsDirector(director, board.number()).board());
        verify(bindings, never()).getTournamentIdByPlayer(director);
        verifyNoInteractions(nodes);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    public void currentDirectorViewWarnsOnlyWhenTheDirectorParticipatesAndHasNoRecordedResult(boolean byId) {
        int lookup = byId ? board.id() : board.number();
        when(bindings.getTournamentIdByTd(director)).thenReturn(Optional.of(tournament));
        BoardViewDto directorOnly = service.viewAsCurrentRole(director, lookup, byId, null);
        assertNull(directorOnly.warning());
        assertEquals(board, directorOnly.protocol().board());
        verifyNoInteractions(nodes);

        when(tournaments.getAllPlayerIds(tournament)).thenReturn(List.of(director));
        clearInvocations(entries);
        BoardViewDto pending = service.viewAsCurrentRole(director, lookup, byId, null);
        UnplayedBoard warning = new UnplayedBoard(tournament, board.id(), board.number());
        assertEquals(warning, pending.warning());
        assertNull(pending.protocol());
        verify(entries, never()).findByTournamentId(any());
        assertEquals(board, service.viewAsCurrentRole(director, lookup, byId, warning).protocol().board());

        UUID nodeId = UUID.randomUUID();
        when(nodes.findNode(director, tournament, board.number())).thenReturn(Optional.of(
                new TournamentNode(nodeId, tournament, 1, 1, List.of(board.number()), null, null)));
        when(entries.findByMeeting(nodeId, board.id())).thenReturn(Optional.of(entry(board, BoardEntryStatus.DRAFT)));
        assertNull(service.viewAsCurrentRole(director, lookup, byId, null).warning());

        when(bindings.getTournamentIdByTd(director)).thenReturn(Optional.of(otherTournament));
        assertThrows(TournamentSelectionChangedException.class, () -> service.viewAsCurrentRole(director, lookup, byId, warning));
    }

    @Test
    public void staleDirectorBindingDoesNotGrantUnrestrictedView() {
        when(bindings.getTournamentIdByTd(player)).thenReturn(Optional.of(tournament));

        TournamentAccessException error = assertThrows(TournamentAccessException.class,
                () -> service.getByNumberAsDirector(player, board.number()));
        assertEquals(TournamentAccessException.Reason.DIRECTOR_REQUIRED, error.getReason());
        verify(boards, never()).findByTournament(any(), anyInt());
    }

    @Test
    public void playerLookupByIdDoesNotUseAnExistingDirectorBinding() {
        when(bindings.getTournamentIdByPlayer(director)).thenReturn(Optional.of(otherTournament));
        when(bindings.getTournamentIdByTd(director)).thenReturn(Optional.of(tournament));

        assertThrows(ResourceNotFoundException.class, () -> service.getByIdAsPlayer(director, board.id()));
        verify(bindings, never()).getTournamentIdByTd(director);
    }

    @Test
    public void sharedBoardIsProtectedByAnyUnfinishedTournamentThePlayerBelongsTo() {
        when(boards.getTournamentIds(board.id())).thenReturn(List.of(tournament, otherTournament));
        when(tournaments.getById(tournament)).thenReturn(tournament(tournament, TournamentStatus.FINISHED));
        when(tournaments.getById(otherTournament)).thenReturn(tournament(otherTournament, TournamentStatus.STARTED));
        when(tournaments.getAllPlayerIds(otherTournament)).thenReturn(List.of(player));
        assertThrows(TournamentAccessException.class, () -> service.getById(player, board.id()));
        assertThrows(TournamentAccessException.class, () -> service.getByNumber(player, board.number()));
        verifyNoInteractions(entries);
    }

    @Test
    public void aStandaloneBoardCanBeReadByIdWithAnEmptyProtocol() {
        when(boards.getTournamentIds(board.id())).thenReturn(List.of());
        TournamentProtocolDto protocol = service.getById(null, board.id());
        assertEquals(board, protocol.board());
        assertTrue(protocol.protocol().isEmpty());
    }

    private TournamentDto tournament(UUID id, TournamentStatus status) {
        return new TournamentDto(id, director, List.of(director), "MP", 8, 2, "Тест", status, true);
    }

    private BoardEntryDto entry(BoardDto board, BoardEntryStatus status) {
        UserDto writer = new UserDto(UUID.randomUUID(), null, "Иван", "Иванов", 5d);
        return new BoardEntryDto(UUID.randomUUID(), board, null, null, writer, "pass", null, null, 0, 0, status, 1);
    }
}
