package thor.bridge_tournament.presentation.telegram;

import org.junit.jupiter.api.Test;
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageReplyMarkup;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.dto.board.BoardEntryConfirmationOutcome;
import thor.bridge_tournament.core.port.input.BoardEntryConfirmationService;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.presentation.telegram.exception.ExceptionHandler;
import thor.bridge_tournament.presentation.telegram.handler.*;
import thor.bridge_tournament.presentation.telegram.handler.CommandHandler;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.*;

public class BoardEntryConfirmationCommandsTests {
    private final UUID userId = UUID.randomUUID();
    private final UUID entryId = UUID.randomUUID();
    private final BoardEntryConfirmationService service = mock(BoardEntryConfirmationService.class);
    private final UserIdentityService identities = mock(UserIdentityService.class);
    private final TelegramClient client = mock(TelegramClient.class);
    private final BoardEntryConfirmationHandler handler = new BoardEntryConfirmationHandler(service, identities);

    @Test
    public void globalConfirmationUsesAuthenticatedUuidAndRevisionWithoutLosingActiveSession() throws Exception {
        CommandHandler command = mock(CommandHandler.class);
        UserSession session = mock(UserSession.class);
        when(command.canHandle("settings")).thenReturn(true);
        when(command.getCommand()).thenReturn(TelegramCommand.fromName("settings").orElseThrow());
        when(command.handle(any(), any(), eq(userId))).thenReturn(Optional.of(session));
        when(identities.resolve(any(), any())).thenReturn(Optional.of(userId));
        when(service.confirm(userId, entryId, 3)).thenReturn(BoardEntryConfirmationOutcome.APPROVED);
        var bot = new TelegramBotMainClass("test-token", new MainCommandHandler(List.of(command), identities),
                new ExceptionHandler(), mock(TelegramCommandMenu.class), client, handler);
        bot.consume(message("/settings"));
        bot.consume(callback(new BoardEntryConfirmationCallback(entryId, BoardEntryConfirmationCallback.Action.CONFIRM, 3).encode()));
        verify(service).confirm(userId, entryId, 3);
        verify(session, never()).handleMessage(any(), any());
        verify(client).execute(any(AnswerCallbackQuery.class));
        verify(client).execute(any(EditMessageReplyMarkup.class));
        bot.consume(message("continue settings"));
        verify(session).handleMessage(any(), eq(client));
    }

    @Test
    public void rejectionAndAlreadyProcessedCallbacksWorkWithoutAnInteractiveSession() throws Exception {
        when(identities.resolve(any(), any())).thenReturn(Optional.of(userId));
        when(service.reject(userId, entryId, 2)).thenReturn(BoardEntryConfirmationOutcome.REJECTED)
                .thenReturn(BoardEntryConfirmationOutcome.ALREADY_PROCESSED);
        Update update = callback(new BoardEntryConfirmationCallback(entryId, BoardEntryConfirmationCallback.Action.REJECT, 2).encode());
        handler.handle(update, client);
        handler.handle(update, client);
        verify(service, times(2)).reject(userId, entryId, 2);
        verify(service, never()).confirm(any(), any(), anyInt());
    }

    @Test
    public void unregisteredUsersAndMalformedCallbacksCannotReachTheInputPort() throws Exception {
        when(identities.resolve(any(), any())).thenReturn(Optional.empty());
        handler.handle(callback(new BoardEntryConfirmationCallback(entryId, BoardEntryConfirmationCallback.Action.CONFIRM, 1).encode()), client);
        handler.handle(callback("entry:confirm:invalid:1"), client);
        verifyNoInteractions(service);
        verify(client).execute(argThat((org.telegram.telegrambots.meta.api.methods.botapimethods.BotApiMethod<?> request) ->
                request instanceof SendMessage sent && sent.getText().contains("/register")));
    }

    @Test
    public void revisionPayloadFitsTelegramLimitAndOlderRevisionIsNotLostInParsing() {
        String payload = new BoardEntryConfirmationCallback(entryId, BoardEntryConfirmationCallback.Action.CONFIRM, Integer.MAX_VALUE).encode();
        assertTrue(payload.getBytes(StandardCharsets.UTF_8).length <= 64);
        assertEquals(Integer.MAX_VALUE, BoardEntryConfirmationCallback.parse(payload).orElseThrow().revision());
    }
}
