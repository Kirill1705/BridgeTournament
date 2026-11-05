package thor.bridge_tournament.presentation.telegram;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageText;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.domain.board.BoardEntryStatus;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.board.*;
import thor.bridge_tournament.core.port.dto.board.RawBoardEntry;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.input.BoardEntryEditService;
import thor.bridge_tournament.presentation.telegram.handler.FixEntryHandler;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.*;

public class FixEntryCommandsTests {
    private final UserDto author = user();
    private final BoardEntryEditService service = mock(BoardEntryEditService.class);
    private final TelegramClient client = mock(TelegramClient.class);
    private final UUID entryId = UUID.randomUUID();

    @BeforeEach
    public void messages() throws Exception {
        when(client.execute(any(SendMessage.class))).thenAnswer(call -> {
            Message result = message("input").getMessage();
            result.setMessageId(123);
            return result;
        });
        when(service.updateLastEntry(eq(author.id()), eq(entryId), eq(2), any()))
                .thenReturn(new PairBoardResult(entryId, "MP", 0, 50, Map.of()));
    }

    @ParameterizedTest
    @CsvSource({"false,false,IMP,4NTxx", "true,false,MP,pass", "true,true,IMP,3H"})
    public void startsAtConfirmationAndRestoresEveryFieldWithOriginalRevision(boolean tournament, boolean director, String countType, String contract) throws Exception {
        RawBoardEntry raw = contract.equals("pass") ? new RawBoardEntry(contract, null, null, 0) : new RawBoardEntry(contract, "W", "H10", -2);
        stub(raw, countType, tournament, director);
        UserSession session = new FixEntryHandler(service).handle(message("/fix"), client, author.id()).orElseThrow();
        assertNotNull(selectionButton(client, "ok"));
        assertNotNull(selectionButton(client, "back"));
        verify(service, never()).updateLastEntry(any(), any(), anyInt(), any());
        assertTrue(session.handleMessage(button("ok"), client));
        verify(service).updateLastEntry(author.id(), entryId, 2, raw);
    }

    @Test
    public void backEditsResultAndCannotChangeBoardOrPairs() throws Exception {
        stub(new RawBoardEntry("4S", "N", "CK", 0), "MP", true, false);
        UserSession session = new FixEntryHandler(service).handle(message("/fix"), client, author.id()).orElseThrow();
        assertFalse(session.handleMessage(button("back"), client));
        assertFalse(session.handleMessage(button("-"), client));
        assertFalse(session.handleMessage(button("1"), client));
        assertTrue(session.handleMessage(button("ok"), client));
        verify(service).updateLastEntry(author.id(), entryId, 2, new RawBoardEntry("4S", "N", "CK", -1));

        UserSession bounded = new FixEntryHandler(service).handle(message("/fix"), client, author.id()).orElseThrow();
        for (int i = 0; i < 9; i++) {
            assertFalse(bounded.handleMessage(button("back"), client));
        }
        List<EditMessageText> edits = mockingDetails(client).getInvocations().stream().map(call -> call.getArgument(0))
                .filter(EditMessageText.class::isInstance).map(EditMessageText.class::cast).toList();
        assertTrue(edits.getLast().getReplyMarkup().getKeyboard().stream().flatMap(List::stream)
                .anyMatch(button -> button.getCallbackData().equals("pass")));
    }

    private void stub(RawBoardEntry raw, String countType, boolean tournament, boolean director) {
        var ns = new PairDto(UUID.randomUUID(), user(), user());
        var ew = new PairDto(UUID.randomUUID(), author, user());
        var entry = new BoardEntryDto(entryId, new BoardDto(107, 7, "N", "-"), tournament ? ns : null,
                tournament ? ew : null, author, raw.contract(), raw.declarer(), raw.lead(), raw.result(), 0, BoardEntryStatus.APPROVED, 2);
        when(service.getLastEntry(author.id())).thenReturn(new BoardEntryEditDto(entry, countType, tournament, director));
    }

    private Update button(String data) {
        Update update = callback(data);
        ((Message) update.getCallbackQuery().getMessage()).setMessageId(123);
        return update;
    }

    private UserDto user() { return new UserDto(UUID.randomUUID(), null, "Иван", "Иванов", 5d); }
}
