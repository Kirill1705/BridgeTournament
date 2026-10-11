package thor.bridge_tournament.core;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import thor.bridge_tournament.core.domain.CurrentTournamentManager;
import thor.bridge_tournament.core.domain.tournament.CountType;
import thor.bridge_tournament.core.domain.tournament.Tournament;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.port.dto.tournament.TournamentDto;
import thor.bridge_tournament.core.port.output.ConfirmationSender;
import thor.bridge_tournament.core.port.output.TransactionalManager;
import thor.bridge_tournament.core.port.output.repository.*;
import thor.bridge_tournament.core.service.TournamentServiceImpl;

import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TournamentLifecycleServiceTests {
    private final UUID director = UUID.randomUUID();
    private final UUID tournamentId = UUID.randomUUID();
    private final CurrentTournamentManager current = mock(CurrentTournamentManager.class);
    private final TournamentRepository repository = mock(TournamentRepository.class);
    private final PairRepository pairs = mock(PairRepository.class);
    private final TournamentNodeRepository nodes = mock(TournamentNodeRepository.class);
    private final BoardRepository boards = mock(BoardRepository.class);
    private final MovementRepository movements = mock(MovementRepository.class);
    private final TournamentServiceImpl service = new TournamentServiceImpl(current, mock(ConfirmationSender.class),
            new TransactionalManager() {
                public <T> T executeTransactional(Supplier<T> action) { return action.get(); }
                public void executeTransactional(Runnable action) { action.run(); }
            }, movements, boards, nodes, pairs);

    @Test
    void startWithoutMovementOnlySavesStartedStateAndNeverPairsPlayersOrLoadsSchedule() {
        var tournament = new Tournament(director, null, null, "Свободная игра", tournamentId, Set.of(director), CountType.MP, TournamentStatus.CREATED, false);
        when(current.getByTd(director)).thenReturn(tournament);
        when(current.getTournamentRepository()).thenReturn(repository);
        service.startTournament(director);
        var saved = org.mockito.ArgumentCaptor.forClass(TournamentDto.class);
        verify(repository).save(saved.capture());
        assertEquals(TournamentStatus.STARTED, saved.getValue().status());
        assertFalse(saved.getValue().withMovement());
        assertNull(saved.getValue().boards());
        assertNull(saved.getValue().rounds());
        verifyNoInteractions(pairs, nodes, boards, movements);
        verify(current, never()).getUserRepository();
        verify(repository, never()).removePlayersWithOutPairs(any());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void publicationAndFinishSaveSelectedDirectorsTournament(boolean finish) {
        when(current.getByTd(director)).thenReturn(tournament(finish ? TournamentStatus.PRELIMINARY_RESULTS : TournamentStatus.STARTED, Set.of(director)));
        when(current.getTournamentRepository()).thenReturn(repository);
        if (finish) {
            service.finishTournament(director);
        } else {
            service.setPreliminaryResultsStatus(director);
        }
        var saved = org.mockito.ArgumentCaptor.forClass(TournamentDto.class);
        verify(repository).save(saved.capture());
        assertEquals(tournamentId, saved.getValue().id());
        assertEquals(finish ? TournamentStatus.FINISHED : TournamentStatus.PRELIMINARY_RESULTS, saved.getValue().status());
        verify(current).getByTd(director);
        verify(current, never()).getByPlayerId(any());
    }

    @ParameterizedTest
    @EnumSource(TournamentStatus.class)
    void staleDirectorPointerDoesNotAuthorizeAnyStatusMutation(TournamentStatus status) {
        when(current.getByTd(director)).thenReturn(tournament(status, Set.of(UUID.randomUUID())));
        assertThrows(DomainValidationException.class, () -> service.startTournament(director));
        assertThrows(DomainValidationException.class, () -> service.setPreliminaryResultsStatus(director));
        assertThrows(DomainValidationException.class, () -> service.finishTournament(director));
        verifyNoInteractions(repository, pairs, nodes, boards, movements);
    }

    @ParameterizedTest
    @EnumSource(value = TournamentStatus.class, names = {"STARTED", "PRELIMINARY_RESULTS", "FINISHED"})
    void repeatedStartFailsBeforePairingOrGeneratingBoardsAndMeetings(TournamentStatus status) {
        when(current.getByTd(director)).thenReturn(tournament(status, Set.of(director)));
        assertThrows(DomainValidationException.class, () -> service.startTournament(director));
        verifyNoInteractions(repository, pairs, nodes, boards, movements);
        verify(current, never()).getUserRepository();
    }

    private Tournament tournament(TournamentStatus status, Set<UUID> directors) {
        return new Tournament(director, 8, 4, "Club", tournamentId, directors, CountType.MP, status, true);
    }
}
