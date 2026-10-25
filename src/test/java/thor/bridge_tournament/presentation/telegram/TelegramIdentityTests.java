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

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TelegramIdentityTests {
    @Test
    void groupCommandSuffixIsNormalizedAndCommandsForOtherBotsAreIgnored() throws Exception {
        var identities = mock(UserIdentityService.class);
        var command = mock(CommandHandler.class);
        var client = mock(TelegramClient.class);
        var userId = UUID.randomUUID();
        var update = TournamentCommandsTests.message("/ADDTD@BridgeTournamentBot");
        when(identities.resolve(any(), isNull())).thenReturn(Optional.of(userId));
        when(command.canHandle("addtd")).thenReturn(true);
        when(command.handle(update, client, userId)).thenReturn(Optional.empty());
        var dispatcher = new MainCommandHandler(List.of(command), identities);

        assertFalse(dispatcher.isAddressedToThisBot("addtd@OtherBot"));
        assertTrue(dispatcher.handle(update, client, "addtd@OtherBot").isEmpty());
        verifyNoInteractions(identities, command, client);
        dispatcher.handle(update, client, "ADDTD@BridgeTournamentBot");
        verify(command).handle(update, client, userId);
    }

    @Test
    void commandResolvesNumericTelegramIdAndPassesInternalUuidToHandler() throws Exception {
        var sender = new User(5_000_000_001L, "Player", false);
        sender.setUserName(null);
        var message = new Message();
        message.setFrom(sender);
        var update = new Update();
        update.setMessage(message);
        var identity = new ExternalIdentity(IdentityProvider.TELEGRAM, "5000000001");
        var internalId = UUID.randomUUID();
        var identities = mock(UserIdentityService.class);
        var command = mock(CommandHandler.class);
        var client = mock(TelegramClient.class);
        when(identities.resolve(identity, null)).thenReturn(Optional.of(internalId));
        when(command.canHandle("create")).thenReturn(true);
        when(command.handle(update, client, internalId)).thenReturn(Optional.empty());

        new MainCommandHandler(List.of(command), identities).handle(update, client, "create");

        verify(identities).resolve(identity, null);
        verify(command).handle(update, client, internalId);
    }

    @Test
    void unregisteredUserCannotRunProtectedCommandAndIsAskedToRegister() throws Exception {
        var identities = mock(UserIdentityService.class);
        var command = mock(CommandHandler.class);
        var client = mock(TelegramClient.class);
        when(command.canHandle("create")).thenReturn(true);
        when(identities.resolve(any(), isNull())).thenReturn(Optional.empty());

        assertTrue(new MainCommandHandler(List.of(command), identities)
                .handle(TournamentCommandsTests.message("/create"), client, "create").isEmpty());

        verify(command, never()).handle(any(), any(), any());
        verify(identities, never()).register(any(), any());
        var response = ArgumentCaptor.forClass(SendMessage.class);
        verify(client).execute(response.capture());
        assertTrue(response.getValue().getText().contains("/register"));
    }

    @Test
    void publicAndUnknownCommandsNeverCreateOrResolveAProfile() throws Exception {
        var identities = mock(UserIdentityService.class);
        var client = mock(TelegramClient.class);
        var handlers = List.<CommandHandler>of(new StartCommandHandler(), new HelpCommandHandler(List.of()),
                new CancelCommandHandler(), new RegisterCommandHandler(identities));
        var dispatcher = new MainCommandHandler(handlers, identities);
        for (String command : List.of("start", "help", "cancel", "register")) {
            dispatcher.handle(TournamentCommandsTests.message("/" + command), client, command);
        }
        assertThrows(CommandNotFoundException.class,
                () -> dispatcher.handle(TournamentCommandsTests.message("/missing"), client, "missing"));
        verifyNoInteractions(identities);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ошибка", "6", "NaN", "Infinity"})
    void registrationSavesOnlyAfterAllFieldsAndValidCategory(String invalidCategory) throws Exception {
        var identities = mock(UserIdentityService.class);
        var client = mock(TelegramClient.class);
        var dispatcher = new MainCommandHandler(List.of(new RegisterCommandHandler(identities)), identities);
        var session = dispatcher.handle(TournamentCommandsTests.message("/register"), client, "register").orElseThrow();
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
    void registrationAllowsExplicitlySkippingCategory() throws Exception {
        var identities = mock(UserIdentityService.class);
        var client = mock(TelegramClient.class);
        var session = new RegisterCommandHandler(identities)
                .handle(TournamentCommandsTests.message("/register"), client, null).orElseThrow();
        assertFalse(session.handleMessage(TournamentCommandsTests.message("Анна"), client));
        assertFalse(session.handleMessage(TournamentCommandsTests.message("Иванова"), client));
        assertTrue(session.handleMessage(TournamentCommandsTests.message("-"), client));
        verify(identities).register(new ExternalIdentity(IdentityProvider.TELEGRAM, "5000000001"),
                new UserDto(null, null, "Анна", "Иванова", null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Анна Иванова", "Анна\tИванова", "Анна\u00a0Иванова", "."})
    void invalidNameOrSurnameKeepsTheSameRegistrationStep(String invalid) throws Exception {
        var identities = mock(UserIdentityService.class);
        var client = mock(TelegramClient.class);
        var session = new RegisterCommandHandler(identities)
                .handle(TournamentCommandsTests.message("/register"), client, null).orElseThrow();

        var error = assertThrows(DomainValidationException.class,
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

        var messages = ArgumentCaptor.forClass(SendMessage.class);
        verify(client, atLeastOnce()).execute(messages.capture());
        assertTrue(messages.getAllValues().stream().anyMatch(message -> message.getText().contains("имя одним словом")));
        assertTrue(messages.getAllValues().stream().anyMatch(message -> message.getText().contains("фамилию одним словом")));
    }
}
