package thor.bridge_tournament.presentation.telegram;

import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.presentation.telegram.exception.CommandNotFoundException;
import thor.bridge_tournament.presentation.telegram.handler.CommandHandler;
import thor.bridge_tournament.presentation.telegram.handler.MainCommandHandler;
import thor.bridge_tournament.presentation.telegram.handler.RegisterCommandHandler;
import thor.bridge_tournament.presentation.telegram.handler.StartCommandHandler;
import thor.bridge_tournament.presentation.telegram.handler.HelpCommandHandler;
import thor.bridge_tournament.presentation.telegram.handler.CancelCommandHandler;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

public class TelegramIdentityTests {
    @Test
    public void groupCommandSuffixIsNormalizedAndCommandsForOtherBotsAreIgnored() throws Exception {
        UserIdentityService identities = mock(UserIdentityService.class);
        CommandHandler command = mock(CommandHandler.class);
        TelegramClient client = mock(TelegramClient.class);
        UUID userId = UUID.randomUUID();
        Update update = TournamentCommandsTests.message("/TOURNAMENTSETTINGS@BridgeTournamentBot");
        when(identities.resolve(any(), isNull())).thenReturn(Optional.of(userId));
        when(command.canHandle("tournamentsettings")).thenReturn(true);
        when(command.getCommand()).thenReturn(TelegramCommand.fromName("tournamentsettings").orElseThrow());
        when(command.handle(update, client, userId)).thenReturn(Optional.empty());
        var dispatcher = new MainCommandHandler(List.of(command), identities);

        assertFalse(dispatcher.isAddressedToThisBot("tournamentsettings@OtherBot"));
        assertTrue(dispatcher.handle(update, client, "tournamentsettings@OtherBot").isEmpty());
        verifyNoInteractions(identities, command, client);
        dispatcher.handle(update, client, "TOURNAMENTSETTINGS@BridgeTournamentBot");
        verify(command).handle(update, client, userId);
    }

    @Test
    public void commandResolvesNumericTelegramIdAndPassesInternalUuidToHandler() throws Exception {
        var sender = new User(5_000_000_001L, "Player", false);
        sender.setUserName(null);
        var message = new Message();
        message.setFrom(sender);
        var update = new Update();
        update.setMessage(message);
        var identity = new ExternalIdentity(IdentityProvider.TELEGRAM, "5000000001");
        UUID internalId = UUID.randomUUID();
        UserIdentityService identities = mock(UserIdentityService.class);
        CommandHandler command = mock(CommandHandler.class);
        TelegramClient client = mock(TelegramClient.class);
        when(identities.resolve(identity, null)).thenReturn(Optional.of(internalId));
        when(command.canHandle("tournament")).thenReturn(true);
        when(command.getCommand()).thenReturn(TelegramCommand.fromName("tournament").orElseThrow());
        when(command.handle(update, client, internalId)).thenReturn(Optional.empty());

        new MainCommandHandler(List.of(command), identities).handle(update, client, "tournament");

        verify(identities).resolve(identity, null);
        verify(command).handle(update, client, internalId);
    }

    @Test
    public void unregisteredUserCannotRunProtectedCommandAndIsAskedToRegister() throws Exception {
        UserIdentityService identities = mock(UserIdentityService.class);
        CommandHandler command = mock(CommandHandler.class);
        TelegramClient client = mock(TelegramClient.class);
        when(command.canHandle("tournament")).thenReturn(true);
        when(command.getCommand()).thenReturn(TelegramCommand.fromName("tournament").orElseThrow());
        when(identities.resolve(any(), isNull())).thenReturn(Optional.empty());

        assertTrue(new MainCommandHandler(List.of(command), identities)
                .handle(TournamentCommandsTests.message("/tournament"), client, "tournament").isEmpty());

        verify(command, never()).handle(any(), any(), any());
        verify(identities, never()).register(any(), any());
        ArgumentCaptor<SendMessage> response = ArgumentCaptor.forClass(SendMessage.class);
        verify(client).execute(response.capture());
        assertTrue(response.getValue().getText().contains("/profile"));
    }

    @Test
    public void publicAndUnknownCommandsNeverCreateOrResolveAProfile() throws Exception {
        UserIdentityService identities = mock(UserIdentityService.class);
        TelegramClient client = mock(TelegramClient.class);
        List<CommandHandler> handlers = List.<CommandHandler>of(new StartCommandHandler(), new HelpCommandHandler(List.of()),
                new CancelCommandHandler(), new RegisterCommandHandler(identities));
        var dispatcher = new MainCommandHandler(handlers, identities);
        for (String command : List.of("start", "help", "cancel")) {
            dispatcher.handle(TournamentCommandsTests.message("/" + command), client, command);
        }
        assertThrows(CommandNotFoundException.class,
                () -> dispatcher.handle(TournamentCommandsTests.message("/missing"), client, "missing"));
        assertThrows(CommandNotFoundException.class,
                () -> dispatcher.handle(TournamentCommandsTests.message("/register"), client, "register"));
        verifyNoInteractions(identities);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ошибка", "6", "NaN", "Infinity"})
    public void registrationSavesOnlyAfterAllFieldsAndValidCategory(String invalidCategory) throws Exception {
        UserIdentityService identities = mock(UserIdentityService.class);
        TelegramClient client = mock(TelegramClient.class);
        UserSession session = new RegisterCommandHandler(identities)
                .handle(TournamentCommandsTests.message("/profile"), client, null).orElseThrow();
        assertFalse(session.handleMessage(TournamentCommandsTests.message(" "), client));
        assertFalse(session.handleMessage(TournamentCommandsTests.message(" Анна "), client));
        assertFalse(session.handleMessage(TournamentCommandsTests.message(" "), client));
        assertFalse(session.handleMessage(TournamentCommandsTests.message(" Иванова "), client));
        assertFalse(session.handleMessage(TournamentCommandsTests.message(invalidCategory), client));
        verifyNoInteractions(identities);

        assertTrue(session.handleMessage(TournamentCommandsTests.message("2.5"), client));
        verify(identities).register(new ExternalIdentity(IdentityProvider.TELEGRAM, "5000000001"),
                new UserDto(null, null, "Анна", "Иванова", 2.5));
        verifyNoMoreInteractions(identities);
    }

    @Test
    public void registrationAllowsExplicitlySkippingCategory() throws Exception {
        UserIdentityService identities = mock(UserIdentityService.class);
        TelegramClient client = mock(TelegramClient.class);
        UserSession session = new RegisterCommandHandler(identities)
                .handle(TournamentCommandsTests.message("/register"), client, null).orElseThrow();
        assertFalse(session.handleMessage(TournamentCommandsTests.message("Анна"), client));
        assertFalse(session.handleMessage(TournamentCommandsTests.message("Иванова"), client));
        assertTrue(session.handleMessage(TournamentCommandsTests.message("-"), client));
        verify(identities).register(new ExternalIdentity(IdentityProvider.TELEGRAM, "5000000001"),
                new UserDto(null, null, "Анна", "Иванова", null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Анна Иванова", "Анна\tИванова", "Анна\u00a0Иванова", "."})
    public void invalidNameOrSurnameKeepsTheSameRegistrationStep(String invalid) throws Exception {
        UserIdentityService identities = mock(UserIdentityService.class);
        TelegramClient client = mock(TelegramClient.class);
        UserSession session = new RegisterCommandHandler(identities)
                .handle(TournamentCommandsTests.message("/register"), client, null).orElseThrow();

        DomainValidationException error = assertThrows(DomainValidationException.class,
                () -> session.handleMessage(TournamentCommandsTests.message(invalid), client));
        assertTrue(error.getMessage().contains("одним словом"));
        assertFalse(session.handleMessage(TournamentCommandsTests.message("Анна"), client));
        assertThrows(DomainValidationException.class,
                () -> session.handleMessage(TournamentCommandsTests.message(invalid), client));
        assertFalse(session.handleMessage(TournamentCommandsTests.message("Иванова"), client));
        verifyNoInteractions(identities);
        assertTrue(session.handleMessage(TournamentCommandsTests.message("-"), client));
        verify(identities).register(new ExternalIdentity(IdentityProvider.TELEGRAM, "5000000001"),
                new UserDto(null, null, "Анна", "Иванова", null));

        ArgumentCaptor<SendMessage> messages = ArgumentCaptor.forClass(SendMessage.class);
        verify(client, atLeastOnce()).execute(messages.capture());
        assertTrue(messages.getAllValues().stream().anyMatch(message -> message.getText().contains("имя одним словом")));
        assertTrue(messages.getAllValues().stream().anyMatch(message -> message.getText().contains("фамилию одним словом")));
    }
}
