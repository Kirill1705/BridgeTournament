package thor.bridge_tournament.presentation.telegram;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.api.objects.chat.Chat;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.domain.settings.*;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.port.dto.UserSettingDto;
import thor.bridge_tournament.core.port.dto.UserTournamentContextDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentContextDto;
import thor.bridge_tournament.core.port.input.SettingsEditor;
import thor.bridge_tournament.core.port.input.TournamentSettingsService;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.core.port.input.UserSettingsService;
import thor.bridge_tournament.presentation.telegram.handler.MainCommandHandler;
import thor.bridge_tournament.presentation.telegram.handler.SettingsCommandHandler;
import thor.bridge_tournament.presentation.telegram.handler.TournamentCommandMenus;
import thor.bridge_tournament.presentation.telegram.handler.TournamentSettingsCommandHandler;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.*;

public class SettingsCommandsTests {
    private enum Mode { ALL, ONLY_OTHER_PLAYERS, NONE }

    private final UUID userId = UUID.randomUUID();
    private final UserSettingsService service = mock(UserSettingsService.class);
    private final TelegramClient client = mock(TelegramClient.class);
    private final BooleanUserSetting confirmation = new BooleanUserSetting(
            SettingKey.REQUEST_RESULT_CONFIRMATION, "Запрашивать подтверждение результатов сдач", true);
    private final BooleanUserSetting notification = new BooleanUserSetting(
            SettingKey.NOTIFY_OWN_BOARD_RESULTS, "Присылать результаты сдач с моим участием", false);

    @BeforeEach
    public void defaults() {
        when(service.getSettings()).thenReturn(List.of(confirmation, notification));
        doReturn(new UserSettingDto<>(confirmation, true)).when(service).getSetting(userId, confirmation.key().name());
        doReturn(new UserSettingDto<>(notification, false)).when(service).getSetting(userId, notification.key().name());
    }

    @Test
    public void tournamentSettingsReuseTheDialogAndAcceptDecimalPercentageText() throws Exception {
        TournamentSettingsService tournaments = mock(TournamentSettingsService.class);
        PercentageSetting trim = TournamentSettings.IMP_TRIM;
        SettingsEditor editor = new SettingsEditor(List.of(trim), key -> new UserSettingDto<>(trim, 0.1),
                (key, value) -> service.setSetting(userId, key, value));
        when(tournaments.editSettings(userId)).thenReturn(editor);
        UserIdentityService identities = mock(UserIdentityService.class);
        TournamentContextDto tournament = new TournamentContextDto(UUID.randomUUID(), TournamentStatus.CREATED, false);
        when(identities.resolve(any(), isNull())).thenReturn(Optional.of(userId));
        when(identities.getTournamentContexts(any())).thenAnswer(call -> Map.of(call.<List<?>>getArgument(0).getFirst(),
                new UserTournamentContextDto(userId, null, tournament)));
        MainCommandHandler dispatcher = dispatcherForMenu(identities, TournamentCommandMenus::tournamentMenu,
                new TournamentSettingsCommandHandler(tournaments));
        UserSession session = dispatcher.handle(message("/tournament"), client, "tournament").orElseThrow();
        assertFalse(session.handleMessage(menuAction(client, TelegramCommand.TOURNAMENT_SETTINGS.getName()), client));
        assertFalse(session.handleMessage(callback(selectionButton(client, ":select:0")), client));
        assertTrue(lastMessage().getText().contains("10%"));
        assertFalse(session.handleMessage(callback(selectionButton(client, ":change")), client));
        assertTrue(lastMessage().getText().contains("от 0% до 50%"));
        assertThrows(DomainValidationException.class, () -> session.handleMessage(message("50"), client));
        verify(service, never()).setSetting(any(), anyString(), anyString());
        assertTrue(session.handleMessage(message("12,5%"), client));
        verify(service).setSetting(userId, trim.key().name(), "12,5%");
        assertTrue(lastMessage().getText().endsWith("— 12,5%."));
    }

    @Test
    public void listsEveryDefinitionAndLeavingAValueDoesNotWriteAnything() throws Exception {
        UserSession session = new SettingsCommandHandler(service).handle(message("/settings"), client, userId).orElseThrow();
        assertEquals(List.of(confirmation.title(), notification.title()),
                selectionButtons(client).stream().map(button -> button.getText()).toList());
        assertTrue(selectionButtons(client).stream()
                .allMatch(button -> button.getCallbackData().getBytes(StandardCharsets.UTF_8).length <= 64));
        assertFalse(session.handleMessage(callback(selectionButton(client, ":select:1")), client));
        assertTrue(lastMessage().getText().contains("Текущее значение: Нет"));
        assertEquals(List.of("Изменить", "Оставить"), selectionButtons(client).stream().map(button -> button.getText()).toList());
        assertTrue(session.handleMessage(callback(selectionButton(client, ":keep")), client));
        verify(service).getSetting(userId, notification.key().name());
        verify(service, never()).setSetting(any(), anyString(), anyString());
    }

    @Test
    public void booleanButtonsSaveForInitiatingUuidAndRepeatedClicksDoNotRepeatWrite() throws Exception {
        UserSession session = new SettingsCommandHandler(service).handle(message("/settings"), client, userId).orElseThrow();
        assertFalse(session.handleMessage(callback(selectionButton(client, ":select:0")), client));
        assertTrue(lastMessage().getText().contains("Текущее значение: Да"));
        assertFalse(session.handleMessage(callback(selectionButton(client, ":change")), client));
        assertEquals(List.of("Да", "Нет"), selectionButtons(client).stream().map(button -> button.getText()).toList());
        String no = selectionButton(client, ":value:1");
        assertTrue(session.handleMessage(callback(no), client));
        assertTrue(session.handleMessage(callback(no), client));
        verify(service, times(1)).setSetting(userId, confirmation.key().name(), "false");
        assertTrue(lastMessage().getText().endsWith("— Нет."));
    }

    @Test
    public void enumWizardListsEveryConstantAndSavesItsCanonicalName() throws Exception {
        var mode = new EnumUserSetting<>(SettingKey.NOTIFY_OWN_BOARD_RESULTS, "Режим", Mode.class, Mode.ALL);
        when(service.getSettings()).thenReturn(List.of(mode));
        doReturn(new UserSettingDto<>(mode, Mode.ALL)).when(service).getSetting(userId, mode.key().name());
        UserSession session = new SettingsCommandHandler(service).handle(message("/settings"), client, userId).orElseThrow();
        assertFalse(session.handleMessage(callback(selectionButton(client, ":select:0")), client));
        assertFalse(session.handleMessage(callback(selectionButton(client, ":change")), client));
        assertEquals(List.of("ALL", "ONLY_OTHER_PLAYERS", "NONE"),
                selectionButtons(client).stream().map(button -> button.getText()).toList());
        assertTrue(session.handleMessage(callback(selectionButton(client, ":value:2")), client));
        verify(service).setSetting(userId, mode.key().name(), "NONE");
    }

    @Test
    public void ignoresForeignUsersChatsStaleButtonsAndFabricatedIndexes() throws Exception {
        var handler = new SettingsCommandHandler(service);
        handler.handle(message("/settings"), client, userId).orElseThrow();
        String old = selectionButton(client, ":select:0");
        UserSession session = handler.handle(message("/settings"), client, userId).orElseThrow();
        assertFalse(session.handleMessage(callback(old), client));
        String select = selectionButton(client, ":select:0");
        Update foreign = callback(select);
        foreign.getCallbackQuery().setFrom(new User(123L, "Другой", false));
        assertFalse(session.handleMessage(foreign, client));
        Update wrongChat = callback(select);
        ((org.telegram.telegrambots.meta.api.objects.message.Message) wrongChat.getCallbackQuery().getMessage())
                .setChat(new Chat(123L, "private"));
        assertFalse(session.handleMessage(wrongChat, client));
        assertFalse(session.handleMessage(callback(select.replace("select:0", "select:999")), client));
        verify(service, never()).getSetting(any(), anyString());
        assertFalse(session.handleMessage(callback(select), client));
        assertFalse(session.handleMessage(callback(select), client));
        assertFalse(session.handleMessage(callback(selectionButton(client, ":change")), client));
        assertFalse(session.handleMessage(message("false"), client));
        assertFalse(session.handleMessage(callback(selectionButton(client, ":value:0").replace("value:0", "value:-1")), client));
        verify(service, never()).setSetting(any(), anyString(), anyString());
    }

    @Test
    public void retryingTelegramReplyDoesNotRepeatSuccessfulDatabaseWrite() throws Exception {
        UserSession session = new SettingsCommandHandler(service).handle(message("/settings"), client, userId).orElseThrow();
        session.handleMessage(callback(selectionButton(client, ":select:0")), client);
        session.handleMessage(callback(selectionButton(client, ":change")), client);
        String yes = selectionButton(client, ":value:0");
        var failed = new AtomicBoolean();
        when(client.execute(any(SendMessage.class))).thenAnswer(call -> {
            SendMessage sent = call.getArgument(0);
            if (sent.getText().startsWith("Настройка сохранена") && !failed.getAndSet(true)) {
                throw new TelegramApiException("simulated delivery failure");
            }
            return null;
        });
        assertFalse(session.handleMessage(callback(yes), client));
        assertTrue(session.handleMessage(callback(yes), client));
        verify(service, times(1)).setSetting(userId, confirmation.key().name(), "true");
    }

    private SendMessage lastMessage() {
        return mockingDetails(client).getInvocations().stream().map(invocation -> invocation.getArgument(0))
                .filter(SendMessage.class::isInstance).map(SendMessage.class::cast).toList().getLast();
    }
}
