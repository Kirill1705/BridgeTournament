package thor.bridge_tournament.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import thor.bridge_tournament.core.domain.BoardEntryWorkflow;
import thor.bridge_tournament.core.domain.board.BoardEntryStatus;
import thor.bridge_tournament.core.domain.settings.*;
import thor.bridge_tournament.core.exception.BoardResultDeliveryException;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.board.*;
import thor.bridge_tournament.core.port.dto.board.PairBoardResult;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.output.BoardResultSender;
import thor.bridge_tournament.core.port.input.TournamentTeamService;
import thor.bridge_tournament.core.port.output.TransactionalManager;
import thor.bridge_tournament.core.port.output.repository.UserSettingsRepository;

import java.util.*;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

public class BoardEntryWorkflowTests {
    private final UserDto north = user();
    private final UserDto south = user();
    private final UserDto east = user();
    private final UserDto west = user();
    private final PairDto ns = new PairDto(UUID.randomUUID(), north, south);
    private final PairDto ew = new PairDto(UUID.randomUUID(), east, west);
    private final BooleanUserSetting confirm = new BooleanUserSetting(SettingKey.REQUEST_RESULT_CONFIRMATION, "Подтверждение", false);
    private final BooleanUserSetting notify = new BooleanUserSetting(SettingKey.NOTIFY_OWN_BOARD_RESULTS, "Уведомления", false);
    private final BooleanUserSetting ownPairPoints = new BooleanUserSetting(SettingKey.SHOW_OWN_PAIR_POINTS, "Своя ось", false);
    private final UserSettingsRepository settings = mock(UserSettingsRepository.class);
    private final BoardResultSender sender = mock(BoardResultSender.class);
    private final QueuedTransactions transactions = new QueuedTransactions();
    private final BoardEntryWorkflow workflow = new BoardEntryWorkflow(settings,
            new UserSettingsRegistry(List.of(confirm, notify, ownPairPoints)), sender, transactions, mock(TournamentTeamService.class));

    @Test
    public void onlyOpponentsPreferencesRequireConfirmationAndStandaloneAndDirectorEntriesDoNot() {
        when(settings.findForUsers(anyCollection(), eq(confirm))).thenReturn(Map.of(east.id(), true, west.id(), false, south.id(), true));
        assertEquals(Set.of(east.id()), workflow.requiredConfirmers(north.id(), ns, ew));
        assertEquals(Set.of(south.id()), workflow.requiredConfirmers(east.id(), ns, ew));
        assertTrue(workflow.requiredConfirmers(UUID.randomUUID(), ns, ew).isEmpty());
        assertTrue(workflow.requiredConfirmers(north.id(), null, null).isEmpty());
        verify(settings, never()).find(any(), any());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void preferencesAreReadInBulkAndOneFailedDeliveryDoesNotPreventOtherNotifications(boolean personalCaption) {
        PairBoardResult result = result(BoardEntryStatus.APPROVED);
        when(settings.findForUsers(anyCollection(), eq(notify))).thenReturn(Map.of(east.id(), true));
        when(settings.findForUsers(anyCollection(), eq(ownPairPoints)))
                .thenReturn(personalCaption ? Map.of(north.id(), true) : Map.of());
        doThrow(new BoardResultDeliveryException(north.id(), "simulated failure")).when(sender)
                .sendProtocol(north.id(), result, personalCaption);
        workflow.afterSaved(result);
        verifyNoInteractions(sender);
        verify(settings).findForUsers(Set.of(north.id(), east.id()), ownPairPoints);
        verify(settings, never()).find(any(), any());
        assertDoesNotThrow(transactions::commit);
        verify(sender).sendProtocol(north.id(), result, personalCaption);
        verify(sender).sendFullResult(east.id(), result, false);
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
        public void commit() {
            List.copyOf(actions).forEach(Runnable::run);
            actions.clear();
        }
    }
}
