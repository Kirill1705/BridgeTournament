package thor.bridge_tournament.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import thor.bridge_tournament.core.domain.TournamentStatusNotifications;
import thor.bridge_tournament.core.domain.settings.BooleanUserSetting;
import thor.bridge_tournament.core.domain.settings.SettingKey;
import thor.bridge_tournament.core.domain.settings.UserSettingsRegistry;
import thor.bridge_tournament.core.domain.tournament.Tournament;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.port.output.BoardResultSender;
import thor.bridge_tournament.core.port.output.TransactionalManager;
import thor.bridge_tournament.core.port.output.repository.UserSettingsRepository;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TournamentStatusNotificationsTests {
    private final UserSettingsRepository settings = mock(UserSettingsRepository.class);
    private final BoardResultSender sender = mock(BoardResultSender.class);
    private final TransactionalManager transactions = mock(TransactionalManager.class);
    private final BooleanUserSetting setting = new BooleanUserSetting(SettingKey.NOTIFY_TOURNAMENT_STATUS, "Статус турнира", true);
    private final TournamentStatusNotifications notifications = new TournamentStatusNotifications(settings,
            new UserSettingsRegistry(List.of(setting)), sender, transactions);

    @ParameterizedTest
    @EnumSource(value = TournamentStatus.class, names = {"STARTED", "PRELIMINARY_RESULTS", "FINISHED"})
    void readsPreferencesOnceAndNotifiesEnabledAndDefaultUsersOnlyAfterCommit(TournamentStatus status) {
        UUID disabled = UUID.randomUUID();
        UUID enabled = UUID.randomUUID();
        UUID defaultUser = UUID.randomUUID();
        var players = List.of(disabled, enabled, defaultUser);
        when(settings.findForUsers(players, setting)).thenReturn(Map.of(disabled, false, enabled, true));
        var commits = new ArrayList<Runnable>();
        doAnswer(call -> commits.add(call.getArgument(0))).when(transactions).afterCommit(any());
        var tournament = mock(Tournament.class);
        when(tournament.getName()).thenReturn("Вечерний");
        when(tournament.getStatus()).thenReturn(status);
        notifications.statusChanged(tournament, List.of(disabled, enabled, defaultUser, enabled));
        verify(settings).findForUsers(players, setting);
        verify(settings, never()).find(any(), any());
        verifyNoInteractions(sender);
        assertEquals(1, commits.size());
        commits.getFirst().run();
        var text = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(sender).sendMessage(eq(List.of(enabled, defaultUser)), text.capture());
        assertTrue(text.getValue().contains("Вечерний"));
        switch (status) {
            case STARTED -> assertTrue(text.getValue().contains("/addtournamententry"));
            case PRELIMINARY_RESULTS -> {
                assertTrue(text.getValue().contains("/tournamentresults"));
                assertTrue(text.getValue().contains("/tournamentprotocols"));
            }
            case FINISHED -> assertTrue(text.getValue().contains("Ввод и коррекция результатов завершены"));
            default -> fail();
        }
        verifyNoMoreInteractions(sender, settings);
    }

    @Test
    void noParticipantsOrEveryoneOptingOutDoesNotScheduleDelivery() {
        notifications.statusChanged(mock(Tournament.class), List.of());
        verifyNoInteractions(settings, transactions, sender);
        UUID disabled = UUID.randomUUID();
        when(settings.findForUsers(List.of(disabled), setting)).thenReturn(Map.of(disabled, false));
        notifications.statusChanged(mock(Tournament.class), List.of(disabled));
        verifyNoInteractions(transactions, sender);
    }
}
