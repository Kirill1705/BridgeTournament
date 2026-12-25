package thor.bridge_tournament.presentation.telegram;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.telegram.telegrambots.meta.api.methods.send.SendDocument;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.board.DealDto;
import thor.bridge_tournament.core.port.dto.board.PairBoardResult;
import thor.bridge_tournament.infrastructure.dds.DdsJavaSolver;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TeamBoardProtocolDto;
import thor.bridge_tournament.presentation.html.HtmlProtocolCreator;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

public class BoardResultMessagesTests {
    private final TelegramClient client = mock(TelegramClient.class);
    private final HtmlProtocolCreator creator = mock(HtmlProtocolCreator.class);
    private final BoardResultMessages messages = new BoardResultMessages(creator);
    private final UUID entryId = UUID.randomUUID();
    private final long chatId = 5_000_000_001L;
    private final List<Path> files = new ArrayList<>();
    private PairBoardResult result;
    @TempDir private Path directory;

    @BeforeEach
    public void defaults() throws Exception {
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
    public void uploadedHtmlShowsContractResultsOnlyAboveOpeningLeadersCardsWhenEnabled() throws Exception {
        var deal = new DealDto(Map.of("N", "AQ95.Q852.KQ4.Q4", "E", "KT4.J3.T9653.A97",
                "S", "876.AKT97.AJ8.J5", "W", "J32.64.72.KT8632"));
        var entry = new BoardEntryDto(entryId, new BoardDto(1, 1, "N", "-", deal), null, null,
                result.entry().writer(), "3NT", "N", "s10", 0, 400);
        var saved = new PairBoardResult(entryId, "IMP", 400, 6d, Map.of(entry, 6d), entry);
        var html = new BoardResultMessages(new HtmlProtocolCreator());
        List<Document> documents = new ArrayList<>();
        doAnswer(call -> {
            SendDocument file = call.getArgument(0);
            documents.add(Jsoup.parse(file.getDocument().getNewMediaFile(), StandardCharsets.UTF_8.name()));
            return null;
        }).when(client).execute(any(SendDocument.class));
        html.sendProtocol(client, chatId, saved, entry.writer().id());
        html.sendProtocol(client, chatId, saved.withOpeningLeads(new DdsJavaSolver("").openingLeads(entry)), entry.writer().id());
        assertTrue(documents.getFirst().select(".lead-card, .lead-title").isEmpty());
        Document document = documents.getLast();
        assertEquals(13, document.select(".lead-card").size());
        assertEquals(13, document.select(".hand-e .lead-card").size());
        assertEquals("+1", document.select("[data-card=sT] .over").text());
        assertEquals("10", document.selectFirst("[data-card=sT]").ownText());
        assertEquals("=", document.select("[data-card=dT] .exact").text());
        assertEquals("-2", document.select("[data-card=cA] .down").text());
    }

    @Test
    public void protocolCaptionHasOnlyDuplicatePointsAndMeaningfulFilename() throws Exception {
        messages.sendProtocol(client, chatId, result, result.entry().writer().id());
        ArgumentCaptor<SendDocument> document = ArgumentCaptor.forClass(SendDocument.class);
        verify(client).execute(document.capture());
        assertEquals(Long.toString(chatId), document.getValue().getChatId());
        assertEquals("IMP для NS: 6.00", document.getValue().getCaption());
        assertEquals("board-7-protocol.html", document.getValue().getDocument().getMediaName());
        verify(client, never()).execute(any(SendMessage.class));
        assertTrue(files.stream().noneMatch(Files::exists));
    }

    @ParameterizedTest
    @CsvSource({"IMP,false", "IMP,true", "MP,false", "MP,true"})
    public void savedResultIncludesBothTeamRowsInTheUploadedHtml(String scoring, boolean scored) throws Exception {
        UserDto writer = result.entry().writer();
        UserDto teammate = new UserDto(UUID.randomUUID(), null, "Олег", "Соколов", 5d);
        PairDto ownPair = new PairDto(UUID.randomUUID(), writer, writer);
        PairDto otherPair = new PairDto(UUID.randomUUID(), teammate, teammate);
        BoardEntryDto own = result.entry();
        BoardEntryDto other = result.protocol().keySet().stream().filter(entry -> !entry.id().equals(entryId))
                .findFirst().orElseThrow();
        boolean matchpoints = scoring.equals("MP");
        Integer points = scored ? (matchpoints ? 2 : 9) : null;
        TeamBoardProtocolDto team = new TeamBoardProtocolDto("Команда <1>", new TeamBoardProtocolDto.Table(ownPair, own),
                new TeamBoardProtocolDto.Table(otherPair, scored ? other : null), points);
        doAnswer(call -> {
            SendDocument file = call.getArgument(0);
            Document document = Jsoup.parse(file.getDocument().getNewMediaFile(), StandardCharsets.UTF_8.name());
            assertEquals(2, document.select(".board-card table").size());
            assertEquals("Командный протокол · Команда <1>", document.select(".team-board-protocol h2").text());
            assertEquals(2, document.select(".team-board-protocol tbody tr").size());
            assertEquals(List.of("Ваша пара Иванова Анна & Иванова Анна", "Сокомандники Соколов Олег & Соколов Олег"),
                    document.select(".team-board-protocol tbody th").eachText());
            assertEquals(2, document.select(".team-board-protocol tbody th br").size());
            assertEquals(List.of("Стол", "Contract", "Declarer", "Lead", "Result", "Очки NS", "NS", "EW"),
                    document.select(".team-board-protocol thead th").eachText());
            assertTrue(document.select(".protocol-table > table th").eachText().contains(matchpoints ? "MP (%)" : "IMP"));
            String score = scored ? (matchpoints ? "2 MP" : "+9 IMP") : "—";
            assertEquals("Командный результат " + score, document.select(".team-board-score").text());
            assertEquals(scored ? "PASS" : "—",
                    document.select(".team-board-protocol tbody tr").last().select("td").first().text());
            return null;
        }).when(client).execute(any(SendDocument.class));

        PairBoardResult saved = new PairBoardResult(entryId, scoring, 420, 6d, result.protocol(), own);
        new BoardResultMessages(new HtmlProtocolCreator()).sendProtocol(client, chatId, saved.withTeamProtocol(team), writer.id());
        verify(client).execute(any(SendDocument.class));
    }

    @Test
    public void confirmationHasOnlyEntryDetailsRawScoreAndTwoRecoverableActions() throws Exception {
        messages.requestConfirmation(client, chatId, result);
        ArgumentCaptor<SendMessage> message = ArgumentCaptor.forClass(SendMessage.class);
        verify(client).execute(message.capture());
        assertEquals(Long.toString(chatId), message.getValue().getChatId());
        assertTrue(message.getValue().getText().contains("Номер сдачи: 7\nКонтракт: 4♠ N\nАтака: ♣K\nРезультат: =\nОчки (NS): 420"));
        List<InlineKeyboardButton> buttons = ((InlineKeyboardMarkup) message.getValue().getReplyMarkup()).getKeyboard().stream().flatMap(List::stream).toList();
        assertEquals(List.of("Подтвердить", "Отклонить"), buttons.stream().map(button -> button.getText()).toList());
        assertEquals(List.of(BoardEntryConfirmationCallback.Action.CONFIRM, BoardEntryConfirmationCallback.Action.REJECT),
                buttons.stream().map(button -> BoardEntryConfirmationCallback.parse(button.getCallbackData()).orElseThrow().action()).toList());
        for (InlineKeyboardButton button : buttons) {
            assertEquals(entryId, BoardEntryConfirmationCallback.parse(button.getCallbackData()).orElseThrow().entryId());
            assertTrue(button.getCallbackData().getBytes(StandardCharsets.UTF_8).length <= 64);
        }
        verify(client, never()).execute(any(SendDocument.class));
        verifyNoInteractions(creator);
    }

    @Test
    public void fullResultComposesPlainEntryDetailsAndProtocolInOrderWithoutConfirmationButtons() throws Exception {
        messages.sendFullResult(client, chatId, result, result.entry().writer().id());
        InOrder order = inOrder(client);
        ArgumentCaptor<SendMessage> message = ArgumentCaptor.forClass(SendMessage.class);
        order.verify(client).execute(message.capture());
        order.verify(client).execute(any(SendDocument.class));
        order.verifyNoMoreInteractions();
        assertTrue(message.getValue().getText().contains("Контракт: 4♠ N"));
        assertNull(message.getValue().getReplyMarkup());
        assertFalse(message.getValue().getText().contains("Подтвердите"));
        verify(creator).create(result.protocol(), result.countType());
        assertTrue(files.stream().noneMatch(Files::exists));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void standaloneCaptionUsesNsEvenWithOwnAxisEnabled(boolean ownPairPoints) throws Exception {
        messages.sendProtocol(client, chatId, result, result.entry().writer().id(), ownPairPoints);
        ArgumentCaptor<SendDocument> document = ArgumentCaptor.forClass(SendDocument.class);
        verify(client).execute(document.capture());
        assertEquals("IMP для NS: 6.00", document.getValue().getCaption());
        assertEquals("board-7-protocol.html", document.getValue().getDocument().getMediaName());
    }

    @Test
    public void failedUploadAlsoDeletesTheTemporaryFileAndPropagatesDeliveryError() throws Exception {
        when(client.execute(any(SendDocument.class))).thenThrow(new TelegramApiException("simulated upload failure"));
        assertThrows(TelegramApiException.class, () -> messages.sendProtocol(client, chatId, result, result.entry().writer().id()));
        assertEquals(1, files.size());
        assertTrue(files.stream().noneMatch(Files::exists));
    }

    @ParameterizedTest
    @CsvSource({"IMP, 6, 0, true, вашей оси, 6.00, false", "IMP, 6, 1, true, вашей оси, 6.00, false",
            "IMP, 6, 2, true, вашей оси, -6.00, false", "IMP, -6, 3, true, вашей оси, 6.00, true",
            "IMP, 0, 2, true, вашей оси, 0.00, false", "MP, 75, 0, true, вашей оси, 75.00, false",
            "MP, 75, 1, true, вашей оси, 75.00, false", "MP, 75, 2, true, вашей оси, 25.00, false",
            "MP, 75, 3, true, вашей оси, 25.00, true", "MP, 100, 2, true, вашей оси, 0.00, false",
            "MP, 50, 3, true, вашей оси, 50.00, false", "IMP, 6, 4, true, NS, 6.00, false",
            "MP, 75, 4, true, NS, 75.00, false", "IMP, 6, 2, false, NS, 6.00, false",
            "MP, 75, 3, false, NS, 75.00, true", "IMP, -6, 0, false, NS, -6.00, false"})
    public void captionUsesPreferenceAndRecipientsSideWithoutChangingHtml(String countType, double nsPoints, int recipient,
            boolean ownPairPoints, String axis, String expected, boolean full) throws Exception {
        List<UserDto> players = java.util.stream.IntStream.range(0, 5)
                .mapToObj(_ -> new UserDto(UUID.randomUUID(), null, "Анна", "Иванова", 5d)).toList();
        var entry = new BoardEntryDto(entryId, result.entry().board(),
                new PairDto(UUID.randomUUID(), players.get(0), players.get(1)),
                new PairDto(UUID.randomUUID(), players.get(2), players.get(3)), players.get(0),
                "4S", "N", "cK", 0, 420);
        Map<BoardEntryDto, Double> protocol = java.util.Map.of(entry, nsPoints);
        result = new PairBoardResult(entryId, countType, 420, nsPoints, protocol, entry);
        if (full) {
            messages.sendFullResult(client, chatId, result, players.get(recipient).id(), ownPairPoints);
        } else {
            messages.sendProtocol(client, chatId, result, players.get(recipient).id(), ownPairPoints);
        }
        ArgumentCaptor<SendDocument> document = ArgumentCaptor.forClass(SendDocument.class);
        verify(client).execute(document.capture());
        assertEquals(countType + " для " + axis + ": " + expected, document.getValue().getCaption());
        verify(creator).create(same(protocol), eq(countType));
        assertEquals(nsPoints, result.duplicatePoints());
    }

    @Test
    public void rejectionSendsOnlyARequestToEnterTheBoardAgainWithoutHtml() throws Exception {
        messages.sendRejection(client, chatId, result.entry());
        ArgumentCaptor<SendMessage> message = ArgumentCaptor.forClass(SendMessage.class);
        verify(client).execute(message.capture());
        assertTrue(message.getValue().getText().contains("№ 7 отклонён"));
        assertTrue(message.getValue().getText().contains("Введите результат заново"));
        verifyNoInteractions(creator);
        verify(client, never()).execute(any(SendDocument.class));
    }

    @Test
    public void passAndPartialWizardFieldsDoNotProduceLiteralNullOrReplaceLettersInsidePass() {
        assertEquals("Номер сдачи: 7\nКонтракт: pass \nАтака: \nРезультат: =",
                BoardResultMessages.formatEntry("Номер сдачи", 7, "pass", null, null, "="));
        assertEquals("Номер сдачи: 7\nКонтракт: 2♥xx W\nАтака: ♦10\nРезультат: -2",
                BoardResultMessages.formatEntry("Номер сдачи", 7, "2Hxx", "W", "D10", "-2"));
    }

    @ParameterizedTest
    @EnumSource(BoardEntryConfirmationCallback.Action.class)
    public void callbacksRoundTripWithoutAnySessionStorage(BoardEntryConfirmationCallback.Action action) {
        var callback = new BoardEntryConfirmationCallback(entryId, action);
        assertEquals(callback, BoardEntryConfirmationCallback.parse(callback.encode()).orElseThrow());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"ok", "entry:confirm", "entry:unknown:00000000-0000-0000-0000-000000000000",
            "entry:confirm:invalid", "entry:confirm:1-1-1-1-1", "entry:reject:00000000-0000-0000-0000-000000000000:extra"})
    public void unrelatedAndMalformedCallbacksAreIgnored(String payload) {
        assertTrue(BoardEntryConfirmationCallback.parse(payload).isEmpty());
    }
}
