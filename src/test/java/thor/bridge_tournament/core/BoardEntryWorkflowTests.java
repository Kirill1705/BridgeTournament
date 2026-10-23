package thor.bridge_tournament.core;

import org.junit.jupiter.api.Test;
import thor.bridge_tournament.core.domain.BoardEntryWorkflow;
import thor.bridge_tournament.core.domain.board.BoardEntryStatus;
import thor.bridge_tournament.core.domain.settings.*;
import thor.bridge_tournament.core.exception.BoardResultDeliveryException;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.board.*;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.output.BoardResultSender;
import thor.bridge_tournament.core.port.output.TransactionalManager;
import thor.bridge_tournament.core.port.output.repository.UserSettingsRepository;

import java.util.*;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BoardEntryWorkflowTests {
    private final UserDto north = user();
    private final UserDto south = user();
    private final UserDto east = user();
    private final UserDto west = user();
    private final PairDto ns = new PairDto(UUID.randomUUID(), north, south);
    private final PairDto ew = new PairDto(UUID.randomUUID(), east, west);
    private final BooleanUserSetting confirm = new BooleanUserSetting(SettingKey.REQUEST_RESULT_CONFIRMATION, "Подтверждение", false);
    private final BooleanUserSetting notify = new BooleanUserSetting(SettingKey.NOTIFY_OWN_BOARD_RESULTS, "Уведомления", false);
    private final UserSettingsRepository settings = mock(UserSettingsRepository.class);
    private final BoardResultSender sender = mock(BoardResultSender.class);
    private final QueuedTransactions transactions = new QueuedTransactions();
    private final BoardEntryWorkflow workflow = new BoardEntryWorkflow(settings,
            new UserSettingsRegistry(List.of(confirm, notify)), sender, transactions);

    @Test
    void onlyOpponentsPreferencesRequireConfirmationAndStandaloneAndDirectorEntriesDoNot() {
        when(settings.findForUsers(anyCollection(), eq(confirm))).thenReturn(Map.of(east.id(), true, west.id(), false, south.id(), true));
        assertEquals(Set.of(east.id()), workflow.requiredConfirmers(north.id(), ns, ew));
        assertEquals(Set.of(south.id()), workflow.requiredConfirmers(east.id(), ns, ew));
        assertTrue(workflow.requiredConfirmers(UUID.randomUUID(), ns, ew).isEmpty());
        assertTrue(workflow.requiredConfirmers(north.id(), null, null).isEmpty());
        verify(settings, never()).find(any(), any());
    }

    @Test
    void draftRequestsWaitForCommitAndUseTheRecipientsSelectedAtSaveTime() {
        var result = result(BoardEntryStatus.DRAFT);
        var recipients = new HashSet<>(Set.of(east.id(), west.id()));
        workflow.afterDraftSaved(result, recipients);
        workflow.afterSaved(result);
        recipients.clear();
        verifyNoInteractions(sender);
        transactions.commit();
        verify(sender).requestConfirmation(east.id(), result);
        verify(sender).requestConfirmation(west.id(), result);
        verifyNoMoreInteractions(sender);
    }

    @Test
    void approvedEntryAlwaysSendsAuthorProtocolAndFullResultOnlyToOtherOptedInPlayers() {
        var result = result(BoardEntryStatus.APPROVED);
        when(settings.findForUsers(anyCollection(), eq(notify))).thenReturn(Map.of(north.id(), true, south.id(), true, east.id(), true));
        workflow.afterSaved(result);
        verifyNoInteractions(sender);
        transactions.commit();
        verify(sender).sendProtocol(north.id(), result);
        verify(sender).sendFullResult(south.id(), result);
        verify(sender).sendFullResult(east.id(), result);
        verifyNoMoreInteractions(sender);
        verify(settings).findForUsers(Set.of(south.id(), east.id(), west.id()), notify);
    }

    @Test
    void oneFailedDeliveryDoesNotPreventNotifyingOtherPlayersOrUndoSavedState() {
        var result = result(BoardEntryStatus.APPROVED);
        when(settings.findForUsers(anyCollection(), eq(notify))).thenReturn(Map.of(east.id(), true));
        doThrow(new BoardResultDeliveryException(north.id(), "simulated failure")).when(sender).sendProtocol(north.id(), result);
        workflow.afterApproved(result);
        assertDoesNotThrow(transactions::commit);
        verify(sender).sendFullResult(east.id(), result);
    }

    @Test
    void rejectionNotifiesOnlyAuthorAfterCommitAndOnlyOpponentsCanRespond() {
        var entry = result(BoardEntryStatus.DRAFT).entry();
        assertTrue(workflow.isOpponent(entry, east.id()));
        assertTrue(workflow.isOpponent(entry, west.id()));
        assertFalse(workflow.isOpponent(entry, north.id()));
        assertFalse(workflow.isOpponent(entry, south.id()));
        assertFalse(workflow.isOpponent(entry, UUID.randomUUID()));
        workflow.afterRejected(entry);
        verifyNoInteractions(sender);
        transactions.commit();
        verify(sender).sendRejection(north.id(), entry);
        verifyNoMoreInteractions(sender);
    }

    private PairBoardResult result(BoardEntryStatus status) {
        var entry = new BoardEntryDto(UUID.randomUUID(), new BoardDto(7, 7, "N", "-"), ns, ew, north,
                "4S", "N", "cK", 0, 420, status, 1);
        return new PairBoardResult(entry.id(), "IMP", 420, 0, status == BoardEntryStatus.DRAFT ? Map.of() : Map.of(entry, 0d), entry);
    }

    private UserDto user() {
        return new UserDto(UUID.randomUUID(), null, "Анна", "Иванова", 5d);
    }

    private static class QueuedTransactions implements TransactionalManager {
        private final List<Runnable> actions = new ArrayList<>();
        public <T> T executeTransactional(Supplier<T> action) { return action.get(); }
        public void executeTransactional(Runnable action) { action.run(); }
        public void afterCommit(Runnable action) { actions.add(action); }
        void commit() {
            List.copyOf(actions).forEach(Runnable::run);
            actions.clear();
        }
    }
}
