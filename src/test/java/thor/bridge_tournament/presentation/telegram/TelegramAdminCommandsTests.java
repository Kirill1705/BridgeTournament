package thor.bridge_tournament.presentation.telegram;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.telegram.telegrambots.meta.api.methods.commands.SetMyCommands;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.api.objects.commands.BotCommand;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.core.port.input.UserService;
import thor.bridge_tournament.presentation.telegram.exception.TelegramAdminAccessException;
import thor.bridge_tournament.presentation.telegram.handler.*;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

public class TelegramAdminCommandsTests {
    private final UserService users = mock(UserService.class);
    private final UserIdentityService identities = mock(UserIdentityService.class);
    private final TelegramClient client = mock(TelegramClient.class);
    private final TelegramAdminAccess admins = new TelegramAdminAccess(List.of("@ThOr1705"));
    private final List<CommandHandler> handlers = List.of(new StartCommandHandler(),
            new RegisterUserCommandHandler(admins, users), new LinkTelegramCommandHandler(admins, users, identities));

    @ParameterizedTest
    @ValueSource(strings = {"registeruser", "linktg"})
    public void nonAdminsCannotInvokeOrContinueAdminCommands(String command) throws Exception {
        var dispatcher = new MainCommandHandler(handlers, identities);
        assertThrows(TelegramAdminAccessException.class, () -> dispatcher.handle(message("/" + command, "guest"), client, command));
        assertThrows(TelegramAdminAccessException.class, () -> dispatcher.handle(message("/" + command, null), client, command));
        verifyNoInteractions(users, identities, client);
        UserSession session = dispatcher.handle(message("/" + command, "thor1705"), client, command).orElseThrow();
        assertThrows(TelegramAdminAccessException.class, () -> session.handleMessage(message("Иван", "guest"), client));
        Update otherActor = message("Иван", "thor1705");
        otherActor.getMessage().getFrom().setId(123L);
        assertThrows(TelegramAdminAccessException.class, () -> session.handleMessage(otherActor, client));
        verifyNoInteractions(users, identities);
    }

    @Test
    public void adminRegistrationReusesWizardAndDoesNotCreateDuplicatesAfterDeliveryFailure() throws Exception {
        UserSession session = new MainCommandHandler(handlers, identities)
                .handle(message("/registeruser", "thor1705"), client, "registeruser").orElseThrow();
        assertFalse(session.handleMessage(message("Иван", "thor1705"), client));
        assertFalse(session.handleMessage(message("Иванов", "thor1705"), client));
        when(client.execute(any(SendMessage.class))).thenThrow(new TelegramApiException("Blocked")).thenReturn(null);
        assertFalse(session.handleMessage(message("-", "thor1705"), client));
        assertTrue(session.handleMessage(message("-", "thor1705"), client));
        verify(users, times(1)).register(new UserDto(null, null, "Иван", "Иванов", null));
        verifyNoInteractions(identities);
    }

    @Test
    public void linkSelectsExistingProfileBySurnameAndPassesOnlyItsUuidAndUsername() throws Exception {
        var first = new UserDto(UUID.randomUUID(), null, "Иван", "Иванов", 2d);
        var second = new UserDto(UUID.randomUUID(), null, "Пётр", "Иванов", 3d);
        when(users.findBySurname("Иванов")).thenReturn(List.of(first, second));
        UserSession session = new MainCommandHandler(handlers, identities)
                .handle(message("/linktg", "thor1705"), client, "linktg").orElseThrow();
        assertFalse(session.handleMessage(message("Иванов", "thor1705"), client));
        ArgumentCaptor<SendMessage> messages = ArgumentCaptor.forClass(SendMessage.class);
        verify(client, atLeastOnce()).execute(messages.capture());
        InlineKeyboardMarkup keyboard = (InlineKeyboardMarkup) messages.getValue().getReplyMarkup();
        String selected = keyboard.getKeyboard().stream().flatMap(List::stream)
                .map(button -> button.getCallbackData()).filter(value -> value.endsWith(second.id().toString())).findFirst().orElseThrow();
        assertFalse(session.handleMessage(callback(selected), client));
        assertFalse(session.handleMessage(callback(selected), client));
        assertFalse(session.handleMessage(message("bad username", "thor1705"), client));
        verify(identities, never()).linkByUsername(any(), any(), any());
        assertTrue(session.handleMessage(message("@Player_Name", "thor1705"), client));
        verify(identities).linkByUsername(second.id(), IdentityProvider.TELEGRAM, "Player_Name");
        verify(users, never()).register(any());
    }

    @Test
    public void adminCommandsAreOnlyAtTheEndOfPersonalMenuAndDisappearAfterUsernameChanges() throws Exception {
        when(identities.getTournamentContexts(any())).thenReturn(Map.of());
        var menu = new TelegramCommandMenu(identities, admins);
        menu.initialize(client, handlers);
        menu.refresh(message("/start", "thor1705"), client);
        menu.refresh(message("/start", "guest"), client);
        ArgumentCaptor<SetMyCommands> requests = ArgumentCaptor.forClass(SetMyCommands.class);
        verify(client, times(3)).execute(requests.capture());
        List<List<String>> names = requests.getAllValues().stream().map(request -> request.getCommands().stream().map(BotCommand::getCommand).toList()).toList();
        assertTrue(names.getFirst().stream().noneMatch(List.of("registeruser", "linktg")::contains));
        assertEquals(List.of("registeruser", "linktg"), names.get(1).subList(names.get(1).size() - 2, names.get(1).size()));
        assertEquals(names.getFirst(), names.getLast());
    }

    @Test
    public void helpAndTypoSuggestionsNeverExposeAdminCommandsEvenToAdmin() throws Exception {
        new HelpCommandHandler(handlers).handle(message("/help", "thor1705"), client, UUID.randomUUID());
        ArgumentCaptor<SendMessage> help = ArgumentCaptor.forClass(SendMessage.class);
        verify(client).execute(help.capture());
        assertFalse(help.getValue().getText().contains("registeruser"));
        assertFalse(help.getValue().getText().contains("linktg"));
        var dispatcher = new MainCommandHandler(handlers, identities);
        assertFalse(dispatcher.suggestCommands("registeruse").contains("registeruser"));
        assertFalse(dispatcher.suggestCommands("linkt").contains("linktg"));
    }

    @Test
    public void startResolvesPreparedProfileWithoutRequestingRegistration() throws Exception {
        UUID userId = UUID.randomUUID();
        when(identities.resolve(any(), eq("prepared_user"))).thenReturn(java.util.Optional.of(userId));
        new MainCommandHandler(handlers, identities).handle(message("/start", "prepared_user"), client, "start");
        verify(identities).resolve(any(), eq("prepared_user"));
        verify(identities, never()).register(any(), any());
    }

    private Update message(String text, String username) {
        Update update = TournamentCommandsTests.message(text);
        update.getMessage().getFrom().setUserName(username);
        return update;
    }

    private Update callback(String value) {
        Message message = message("", "thor1705").getMessage();
        var callback = new CallbackQuery();
        callback.setId("admin-click");
        callback.setFrom(message.getFrom());
        callback.setMessage(message);
        callback.setData(value);
        var update = new Update();
        update.setCallbackQuery(callback);
        return update;
    }
}
