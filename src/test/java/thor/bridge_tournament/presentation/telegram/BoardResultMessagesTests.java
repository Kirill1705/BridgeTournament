package thor.bridge_tournament.presentation.telegram;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.telegram.telegrambots.meta.api.methods.send.SendDocument;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.board.PairBoardResult;
import thor.bridge_tournament.presentation.html.HtmlProtocolCreator;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BoardResultMessagesTests {
    private final TelegramClient client = mock(TelegramClient.class);
    private final HtmlProtocolCreator creator = mock(HtmlProtocolCreator.class);
    private final BoardResultMessages messages = new BoardResultMessages(creator);
    private final UUID entryId = UUID.randomUUID();
    private final long chatId = 5_000_000_001L;
    private final List<Path> files = new ArrayList<>();
    private PairBoardResult result;
    @TempDir private Path directory;

    @BeforeEach
    void defaults() throws Exception {
        var writer = new UserDto(UUID.randomUUID(), null, "Анна", "Иванова", 5d);
        var board = new BoardDto(107, 7, "N", "-");
        var other = new BoardEntryDto(UUID.randomUUID(), board, null, null, writer, "pass", null, null, 0, 0);
        var entry = new BoardEntryDto(entryId, board, null, null, writer, "4S", "N", "cK", 0, 420);
        var protocol = new LinkedHashMap<BoardEntryDto, Double>();
        protocol.put(other, -6d);
        protocol.put(entry, 6d);
        result = new PairBoardResult(entryId, "IMP", 420, 6d, protocol);
        when(creator.create(anyMap(), anyString())).thenAnswer(call -> {
            Path file = Files.createTempFile(directory, "temporary-", ".html");
            files.add(file);
            return file.toFile();
        });
        when(client.execute(any(SendDocument.class))).thenAnswer(call -> {
            SendDocument document = call.getArgument(0);
            assertTrue(document.getDocument().getNewMediaFile().exists(), "Upload must finish before deleting the file");
            return null;
        });
    }

    @Test
    void protocolOnlyHasTheExistingScoreCaptionAndMeaningfulFilename() throws Exception {
        messages.sendProtocol(client, chatId, result);
        var document = ArgumentCaptor.forClass(SendDocument.class);
        verify(client).execute(document.capture());
        assertEquals(Long.toString(chatId), document.getValue().getChatId());
        assertEquals("Номер сдачи: 7. Очки: 420. IMP: 6.00", document.getValue().getCaption());
        assertEquals("board-7-protocol.html", document.getValue().getDocument().getMediaName());
        verify(client, never()).execute(any(SendMessage.class));
        assertTrue(files.stream().noneMatch(Files::exists));
    }

    @Test
    void confirmationHasOnlyEntryDetailsRawScoreAndTwoRecoverableActions() throws Exception {
        messages.requestConfirmation(client, chatId, result);
        var message = ArgumentCaptor.forClass(SendMessage.class);
        verify(client).execute(message.capture());
        assertEquals(Long.toString(chatId), message.getValue().getChatId());
        assertTrue(message.getValue().getText().contains("Номер сдачи: 7\nКонтракт: 4♠ N\nАтака: ♣K\nРезультат: =\nОчки (NS): 420"));
        var buttons = ((InlineKeyboardMarkup) message.getValue().getReplyMarkup()).getKeyboard().stream().flatMap(List::stream).toList();
        assertEquals(List.of("Подтвердить", "Отклонить"), buttons.stream().map(button -> button.getText()).toList());
        assertEquals(List.of(BoardEntryConfirmationCallback.Action.CONFIRM, BoardEntryConfirmationCallback.Action.REJECT),
                buttons.stream().map(button -> BoardEntryConfirmationCallback.parse(button.getCallbackData()).orElseThrow().action()).toList());
        for (var button : buttons) {
            assertEquals(entryId, BoardEntryConfirmationCallback.parse(button.getCallbackData()).orElseThrow().entryId());
            assertTrue(button.getCallbackData().getBytes(StandardCharsets.UTF_8).length <= 64);
        }
        verify(client, never()).execute(any(SendDocument.class));
        verifyNoInteractions(creator);
    }

    @Test
    void fullResultComposesPlainEntryDetailsAndProtocolInOrderWithoutConfirmationButtons() throws Exception {
        messages.sendFullResult(client, chatId, result);
        var order = inOrder(client);
        var message = ArgumentCaptor.forClass(SendMessage.class);
        order.verify(client).execute(message.capture());
        order.verify(client).execute(any(SendDocument.class));
        order.verifyNoMoreInteractions();
        assertTrue(message.getValue().getText().contains("Контракт: 4♠ N"));
        assertNull(message.getValue().getReplyMarkup());
        assertFalse(message.getValue().getText().contains("Подтвердите"));
        verify(creator).create(result.protocol(), result.countType());
        assertTrue(files.stream().noneMatch(Files::exists));
    }

    @Test
    void standaloneCaptionKeepsDatabaseIdWhileFilenameUsesActualBoardNumber() throws Exception {
        messages.sendProtocol(client, chatId, result, "Идентификатор сдачи", 107);
        var document = ArgumentCaptor.forClass(SendDocument.class);
        verify(client).execute(document.capture());
        assertTrue(document.getValue().getCaption().startsWith("Идентификатор сдачи: 107."));
        assertEquals("board-7-protocol.html", document.getValue().getDocument().getMediaName());
    }

    @Test
    void failedUploadAlsoDeletesTheTemporaryFileAndPropagatesDeliveryError() throws Exception {
        when(client.execute(any(SendDocument.class))).thenThrow(new TelegramApiException("simulated upload failure"));
        assertThrows(TelegramApiException.class, () -> messages.sendProtocol(client, chatId, result));
        assertEquals(1, files.size());
        assertTrue(files.stream().noneMatch(Files::exists));
    }

    @Test
    void rejectionSendsOnlyARequestToEnterTheBoardAgainWithoutHtml() throws Exception {
        messages.sendRejection(client, chatId, result.entry());
        var message = ArgumentCaptor.forClass(SendMessage.class);
        verify(client).execute(message.capture());
        assertTrue(message.getValue().getText().contains("№ 7 отклонён"));
        assertTrue(message.getValue().getText().contains("Введите результат заново"));
        verifyNoInteractions(creator);
        verify(client, never()).execute(any(SendDocument.class));
    }

    @Test
    void passAndPartialWizardFieldsDoNotProduceLiteralNullOrReplaceLettersInsidePass() {
        assertEquals("Номер сдачи: 7\nКонтракт: pass \nАтака: \nРезультат: =",
                BoardResultMessages.formatEntry("Номер сдачи", 7, "pass", null, null, "="));
        assertEquals("Номер сдачи: 7\nКонтракт: 2♥xx W\nАтака: ♦10\nРезультат: -2",
                BoardResultMessages.formatEntry("Номер сдачи", 7, "2Hxx", "W", "D10", "-2"));
    }

    @ParameterizedTest
    @EnumSource(BoardEntryConfirmationCallback.Action.class)
    void callbacksRoundTripWithoutAnySessionStorage(BoardEntryConfirmationCallback.Action action) {
        var callback = new BoardEntryConfirmationCallback(entryId, action);
        assertEquals(callback, BoardEntryConfirmationCallback.parse(callback.encode()).orElseThrow());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"ok", "entry:confirm", "entry:unknown:00000000-0000-0000-0000-000000000000",
            "entry:confirm:invalid", "entry:confirm:1-1-1-1-1", "entry:reject:00000000-0000-0000-0000-000000000000:extra"})
    void unrelatedAndMalformedCallbacksAreIgnored(String payload) {
        assertTrue(BoardEntryConfirmationCallback.parse(payload).isEmpty());
    }
}
