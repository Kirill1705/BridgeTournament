package thor.bridge_tournament.presentation.telegram;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.telegram.telegrambots.client.okhttp.OkHttpTelegramClient;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.api.objects.chat.Chat;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.domain.settings.*;
import thor.bridge_tournament.core.port.dto.UserSettingDto;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.core.port.input.UserSettingsService;
import thor.bridge_tournament.presentation.telegram.exception.ExceptionHandler;
import thor.bridge_tournament.presentation.telegram.handler.CancelCommandHandler;
import thor.bridge_tournament.presentation.telegram.handler.MainCommandHandler;
import thor.bridge_tournament.presentation.telegram.handler.SettingsCommandHandler;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.*;

class SettingsCommandsTests {
    private enum Mode { ALL, ONLY_OTHER_PLAYERS, NONE }

    private final UUID userId = UUID.randomUUID();
    private final UserSettingsService service = mock(UserSettingsService.class);
    private final TelegramClient client = mock(TelegramClient.class);
    private final BooleanUserSetting confirmation = new BooleanUserSetting(
            SettingKey.REQUEST_RESULT_CONFIRMATION, "Запрашивать подтверждение результатов сдач", true);
    private final BooleanUserSetting notification = new BooleanUserSetting(
            SettingKey.NOTIFY_OWN_BOARD_RESULTS, "Присылать результаты сдач с моим участием", false);

    @BeforeEach
    void defaults() {
        when(service.getSettings()).thenReturn(List.of(confirmation, notification));
        doReturn(new UserSettingDto<>(confirmation, true)).when(service).getSetting(userId, confirmation.key().name());
        doReturn(new UserSettingDto<>(notification, false)).when(service).getSetting(userId, notification.key().name());
    }

    @Test
    void listsEveryDefinitionAndLeavingAValueDoesNotWriteAnything() throws Exception {
        var session = new SettingsCommandHandler(service).handle(message("/settings"), client, userId).orElseThrow();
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
    void booleanButtonsSaveForInitiatingUuidAndRepeatedClicksDoNotRepeatWrite() throws Exception {
        var session = new SettingsCommandHandler(service).handle(message("/settings"), client, userId).orElseThrow();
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
    void enumWizardListsEveryConstantAndSavesItsCanonicalName() throws Exception {
        var mode = new EnumUserSetting<>(SettingKey.NOTIFY_OWN_BOARD_RESULTS, "Режим", Mode.class, Mode.ALL);
        when(service.getSettings()).thenReturn(List.of(mode));
        doReturn(new UserSettingDto<>(mode, Mode.ALL)).when(service).getSetting(userId, mode.key().name());
        var session = new SettingsCommandHandler(service).handle(message("/settings"), client, userId).orElseThrow();
        assertFalse(session.handleMessage(callback(selectionButton(client, ":select:0")), client));
        assertFalse(session.handleMessage(callback(selectionButton(client, ":change")), client));
        assertEquals(List.of("ALL", "ONLY_OTHER_PLAYERS", "NONE"),
                selectionButtons(client).stream().map(button -> button.getText()).toList());
        assertTrue(session.handleMessage(callback(selectionButton(client, ":value:2")), client));
        verify(service).setSetting(userId, mode.key().name(), "NONE");
    }

    @Test
    void ignoresForeignUsersChatsStaleButtonsAndFabricatedIndexes() throws Exception {
        var handler = new SettingsCommandHandler(service);
        handler.handle(message("/settings"), client, userId).orElseThrow();
        String old = selectionButton(client, ":select:0");
        var session = handler.handle(message("/settings"), client, userId).orElseThrow();
        assertFalse(session.handleMessage(callback(old), client));
        String select = selectionButton(client, ":select:0");
        var foreign = callback(select);
        foreign.getCallbackQuery().setFrom(new User(123L, "Другой", false));
        assertFalse(session.handleMessage(foreign, client));
        var wrongChat = callback(select);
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
    void retryingTelegramReplyDoesNotRepeatSuccessfulDatabaseWrite() throws Exception {
        var session = new SettingsCommandHandler(service).handle(message("/settings"), client, userId).orElseThrow();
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

    @Test
    void cancelDoesNotSaveAndUnregisteredUsersCannotOpenSettings() throws Exception {
        var identities = mock(UserIdentityService.class);
        when(identities.resolve(any(), isNull())).thenReturn(Optional.of(userId));
        var dispatcher = new MainCommandHandler(List.of(new SettingsCommandHandler(service), new CancelCommandHandler()), identities);
        try (var clients = mockConstruction(OkHttpTelegramClient.class)) {
            var bot = new TelegramBotMainClass("test-token", dispatcher, new ExceptionHandler(), mock(TelegramCommandMenu.class));
            bot.consume(message("/settings"));
            String select = selectionButton(clients.constructed().getFirst(), ":select:0");
            bot.consume(callback(select));
            bot.consume(message("/cancel"));
            bot.consume(callback(select));
            verify(service, never()).setSetting(any(), anyString(), anyString());
        }
        clearInvocations(service);
        when(identities.resolve(any(), isNull())).thenReturn(Optional.empty());
        assertTrue(dispatcher.handle(message("/settings"), client, "settings").isEmpty());
        verifyNoInteractions(service);
    }

    private SendMessage lastMessage() {
        return mockingDetails(client).getInvocations().stream().map(invocation -> invocation.getArgument(0))
                .filter(SendMessage.class::isInstance).map(SendMessage.class::cast).toList().getLast();
    }
}
