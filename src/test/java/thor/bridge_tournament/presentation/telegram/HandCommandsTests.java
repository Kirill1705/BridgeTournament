package thor.bridge_tournament.presentation.telegram;

import thor.bridge_tournament.core.port.dto.UserTournamentContextDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentContextDto;
import thor.bridge_tournament.presentation.telegram.handler.TournamentCommandMenus;
import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageText;
import org.telegram.telegrambots.meta.api.methods.GetFile;
import org.telegram.telegrambots.meta.api.objects.File;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import org.telegram.telegrambots.meta.api.objects.photo.PhotoSize;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.domain.board.Direction;
import thor.bridge_tournament.core.domain.card.Card;
import thor.bridge_tournament.core.domain.card.Hand;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.exception.HandConflictConfirmationRequiredException;
import thor.bridge_tournament.core.exception.HandOverwriteConfirmationRequiredException;
import thor.bridge_tournament.core.port.dto.board.BoardHandConflictDto;
import thor.bridge_tournament.core.port.dto.board.BoardHandContextDto;
import thor.bridge_tournament.core.port.dto.board.BoardHandResultDto;
import thor.bridge_tournament.core.port.dto.board.DealDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentChoiceDto;
import thor.bridge_tournament.core.port.input.BoardDealService;
import thor.bridge_tournament.core.port.input.BoardDealService.DealClear;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.core.port.output.HandPhotoArchive;
import thor.bridge_tournament.core.port.output.HandPhotoArchive.Outcome;
import thor.bridge_tournament.presentation.telegram.exception.ExceptionHandler;
import thor.bridge_tournament.presentation.telegram.handler.ClearDealHandler;
import thor.bridge_tournament.presentation.telegram.handler.HandHandler;
import thor.bridge_tournament.presentation.telegram.handler.MainCommandHandler;
import thor.bridge_tournament.presentation.telegram.handler.RestoreHandHandler;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.dispatcherForMenu;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.menuAction;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.callback;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.message;

public class HandCommandsTests {
    private static final String HAND = "AT64..J9854.KQJ6";
    private final BoardDealService service = mock(BoardDealService.class);
    private final HandPhotos photos = mock(HandPhotos.class);
    private final TelegramClient client = mock(TelegramClient.class);
    private final UUID user = UUID.randomUUID();
    private final UUID tournament = UUID.randomUUID();

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void dialogueShowsContextThenSidesAndExamplesAndSavesWithAuthorsUuid(boolean directorFallback) throws Exception {
        UserSession session = start(directorFallback);
        assertNull(lastMessage().getReplyMarkup());
        assertTrue(lastMessage().getText().contains("Турнир для теста"));
        assertEquals(directorFallback, lastMessage().getText().contains("турнир судьи"));
        assertFalse(session.handleMessage(message("0"), client));
        assertNull(lastMessage().getReplyMarkup());
        assertFalse(session.handleMessage(message("1"), client));
        InlineKeyboardMarkup sides = (InlineKeyboardMarkup) lastMessage().getReplyMarkup();
        assertEquals(java.util.List.of("N", "E", "S", "W"), sides.getKeyboard().getFirst().stream().map(button -> button.getText()).toList());
        String north = button(0);
        Update otherUser = callback(north);
        otherUser.getCallbackQuery().setFrom(new User(42L, "Другой", false));
        assertFalse(session.handleMessage(otherUser, client));
        Update otherChat = callback(north);
        otherChat.getCallbackQuery().getMessage().getChat().setId(101L);
        assertFalse(session.handleMessage(otherChat, client));
        assertFalse(session.handleMessage(callback("old:N"), client));
        assertFalse(session.handleMessage(message("N"), client));
        assertFalse(session.handleMessage(callback(north), client));
        assertTrue(lastMessage().getText().contains("AK54.QJT5.65.KJ2"));
        assertTrue(lastMessage().getText().contains(HAND));
        assertFalse(session.handleMessage(callback(north), client));
        assertTrue(session.handleMessage(message(HAND), client));
        assertTrue(session.handleMessage(message(HAND), client));
        verify(service, times(1)).setHand(user, tournament, 1, Direction.N, HAND, null);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void autoRestorationIsAnnouncedAfterThirdHandFromTextOrPhoto(boolean photoInput) throws Exception {
        UserSession session = start(false);
        session.handleMessage(message("1"), client);
        session.handleMessage(callback(button(0)), client);
        when(service.setHand(user, tournament, 1, Direction.N, HAND, null)).thenReturn(true);
        Update input = message(HAND);
        if (photoInput) {
            when(photos.recognize(anyString(), eq("large"), eq(client))).thenReturn(recognizedPhoto());
            assertFalse(session.handleMessage(photo(null), client));
            verify(service, never()).setHand(any(), any(), anyInt(), any(), any(), any());
            input = callback(button(0));
        }
        assertTrue(session.handleMessage(input, client));
        verify(service).setHand(user, tournament, 1, Direction.N, HAND, null);
        assertEquals("Рука N сдачи 1 сохранена.\nЧетвёртая рука автоматически восстановлена.", lastMessage().getText());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void overwriteRequiresExplicitConfirmationAndStaleButtonsCannotOverwriteAgain(boolean accept) throws Exception {
        UserSession session = start(false);
        session.handleMessage(message("1"), client);
        when(service.getHandForEntry(user, tournament, 1, Direction.N)).thenReturn("old-hand");
        session.handleMessage(callback(button(0)), client);
        assertTrue(lastMessage().getText().contains("old-hand"));
        assertFalse(lastMessage().getText().contains("Введите 13 карт"));
        String yes = button(0);
        String no = button(1);
        assertFalse(session.handleMessage(message(HAND), client));
        assertFalse(session.handleMessage(message("да"), client));
        assertFalse(session.handleMessage(callback("old:yes"), client));
        verify(service, never()).setHand(any(), any(), anyInt(), any(), any(), any());
        if (accept) {
            doThrow(new HandOverwriteConfirmationRequiredException("newer-hand"))
                    .when(service).setHand(user, tournament, 1, Direction.N, HAND, "old-hand");
            assertFalse(session.handleMessage(callback(yes), client));
            assertTrue(lastMessage().getText().contains("Введите 13 карт"));
            assertFalse(session.handleMessage(message(HAND), client));
            String newYes = button(0);
            assertNotEquals(yes, newYes);
            assertFalse(session.handleMessage(callback(yes), client));
            assertFalse(session.handleMessage(callback(newYes), client));
            assertTrue(session.handleMessage(message(HAND), client));
            verify(service, times(1)).setHand(user, tournament, 1, Direction.N, HAND, "newer-hand");
        } else {
            assertTrue(session.handleMessage(callback(no), client));
            verify(service, never()).setHand(any(), any(), anyInt(), any(), any(), any());
            assertTrue(lastMessage().getText().contains("отменена"));
        }
    }

    @Test
    public void photoShowsFourSuitsAndFlagsOnlyScoresBelowConfiguredThresholdBeforeSaving() throws Exception {
        UserSession session = start(false);
        session.handleMessage(message("1"), client);
        session.handleMessage(callback(button(0)), client);
        Update photo = photo(null);
        assertTrue(session.useBackgroundWorker(photo));
        when(photos.getAttentionThreshold()).thenReturn(.85);
        when(photos.recognize(anyString(), eq("large"), eq(client))).thenReturn(recognizedPhoto());
        assertFalse(session.handleMessage(photo, client));
        assertTrue(lastMessage().getText().contains("♠ A1064\n♥ —\n♦ J9854\n♣ KQJ6"));
        assertTrue(lastMessage().getText().contains("Особенно обратите внимание на: 10♠, K♣\n"));
        InlineKeyboardMarkup buttons = (InlineKeyboardMarkup) lastMessage().getReplyMarkup();
        assertEquals(List.of(List.of("Верно", "Отмена"), List.of("Повторить ввод", "Редактировать")), buttons.getKeyboard().stream()
                .map(row -> row.stream().map(button -> button.getText()).toList()).toList());
        verify(service, never()).setHand(any(), any(), anyInt(), any(), any(), any());
        String confirm = button(0);
        assertTrue(session.handleMessage(callback(confirm), client));
        assertTrue(lastMessage().getText().contains("Рука N сдачи 1 сохранена"));
        assertTrue(session.handleMessage(callback(confirm), client));
        verify(service, times(1)).setHand(user, tournament, 1, Direction.N, HAND, null);
    }

    @Test
    public void editingPhotoReplacesCardsInTheSameMessageAndOnlySavesAfterAnotherConfirmation() throws Exception {
        UserSession session = start(false);
        session.handleMessage(message("1"), client);
        session.handleMessage(callback(button(0)), client);
        when(photos.getAttentionThreshold()).thenReturn(.85);
        when(photos.recognize(anyString(), eq("large"), eq(client))).thenReturn(recognizedPhoto());
        session.handleMessage(photo(null), client);
        String obsolete = button(0);
        assertFalse(session.handleMessage(photoCallback(button(3)), client));
        assertTrue(lastEdit().getText().contains("Выберите карту, которую нужно заменить"));
        assertFalse(session.handleMessage(photoCallback(obsolete), client));
        assertFalse(session.handleMessage(photoCallback(editButton("10♠")), client));
        assertFalse(session.handleMessage(photoCallback(editButton("♠")), client));
        assertFalse(lastEdit().getReplyMarkup().getKeyboard().stream().flatMap(List::stream)
                .anyMatch(candidate -> List.of("A", "10", "6", "4").contains(candidate.getText())));
        assertFalse(session.handleMessage(photoCallback(editButton("Назад")), client));
        assertFalse(session.handleMessage(photoCallback(editButton("♥")), client));
        assertFalse(session.handleMessage(photoCallback(editButton("8")), client));
        assertTrue(lastEdit().getText().contains("♠ A64\n♥ 8\n♦ J9854\n♣ KQJ6"));
        assertTrue(lastEdit().getText().contains("Особенно обратите внимание на: K♣\n"));

        session.handleMessage(photoCallback(editButton("Редактировать")), client);
        session.handleMessage(photoCallback(editButton("K♣")), client);
        session.handleMessage(photoCallback(editButton("♥")), client);
        session.handleMessage(photoCallback(editButton("Q")), client);
        assertTrue(lastEdit().getText().contains("♠ A64\n♥ Q8\n♦ J9854\n♣ QJ6"));
        assertFalse(lastEdit().getText().contains("Особенно обратите внимание"));
        verify(service, never()).setHand(any(), any(), anyInt(), any(), any(), any());
        verify(photos, never()).acceptCapture(anyString(), anyString());
        assertTrue(session.handleMessage(photoCallback(editButton("Верно")), client));
        verify(service).setHand(user, tournament, 1, Direction.N, "A64.Q8.J9854.QJ6", null);
        ArgumentCaptor<String> requestId = ArgumentCaptor.forClass(String.class);
        verify(photos).recognize(requestId.capture(), eq("large"), eq(client));
        verify(photos).acceptCapture(requestId.getValue(), "A64.Q8.J9854.QJ6");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void retryAndCancelDiscardUnconfirmedPhotoAndInvalidateButtons(boolean retry) throws Exception {
        UserSession session = start(false);
        session.handleMessage(message("1"), client);
        session.handleMessage(callback(button(0)), client);
        when(photos.recognize(anyString(), eq("large"), eq(client))).thenReturn(recognizedPhoto());
        assertFalse(session.handleMessage(photo(null), client));
        String obsolete = button(0);
        assertEquals(!retry, session.handleMessage(callback(button(retry ? 2 : 1)), client));
        assertEquals(!retry, session.handleMessage(callback(obsolete), client));
        verify(service, never()).setHand(any(), any(), anyInt(), any(), any(), any());
        if (retry) {
            assertTrue(lastMessage().getText().contains("Введите 13 карт руки N или пришлите её фото"));
            assertTrue(session.handleMessage(message(HAND), client));
            verify(service).setHand(user, tournament, 1, Direction.N, HAND, null);
        } else {
            assertTrue(lastMessage().getText().contains("Ввод руки отменён"));
        }
        ArgumentCaptor<String> requestId = ArgumentCaptor.forClass(String.class);
        verify(photos).recognize(requestId.capture(), eq("large"), eq(client));
        verify(photos).discardCapture(requestId.getValue());
        verify(photos, never()).acceptCapture(anyString(), anyString());
    }

    @Test
    public void recognitionAdapterDownloadsTelegramPhotoAndParsesTheWorkerResponse() throws Exception {
        byte[] photo = {7, 8, 9};
        File file = new File("large", "unique", (long) photo.length, "photos/hand.jpg");
        when(client.execute(GetFile.builder().fileId("large").build())).thenReturn(file);
        when(client.downloadFileAsStream(file)).thenAnswer(invocation -> new ByteArrayInputStream(photo));
        var body = new AtomicReference<byte[]>();
        var requestId = new AtomicReference<String>();
        var accept = new AtomicReference<String>();
        var diagnostics = new AtomicReference<String>();
        var status = new AtomicInteger(200);
        var cardCount = new AtomicReference<String>();
        var reason = new AtomicReference<String>();
        var response = new AtomicReference<>("""
                {"hand":"AT64..J9854.KQJ6","confidence":{"AS":0.96,"TS":0.8,"6S":0.96,"4S":0.96,
                "JD":0.96,"9D":0.96,"8D":0.96,"5D":0.96,"4D":0.85,"KC":0.84,"QC":0.96,"JC":0.96,"6C":0.96}}
                """.getBytes(StandardCharsets.US_ASCII));
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/recognize", exchange -> {
            try (exchange) {
                requestId.set(exchange.getRequestHeaders().getFirst("X-Request-ID"));
                accept.set(exchange.getRequestHeaders().getFirst("Accept"));
                diagnostics.set(exchange.getRequestHeaders().getFirst("X-Recognition-Diagnostics"));
                body.set(exchange.getRequestBody().readAllBytes());
                byte[] json = response.get();
                if (cardCount.get() != null) exchange.getResponseHeaders().set("X-Recognized-Card-Count", cardCount.get());
                if (reason.get() != null) exchange.getResponseHeaders().set("X-Recognition-Result", reason.get());
                exchange.sendResponseHeaders(status.get(), json.length == 0 ? -1 : json.length);
                if (json.length > 0) exchange.getResponseBody().write(json);
            }
        });
        server.start();
        try {
            HandPhotoArchive archive = mock(HandPhotoArchive.class);
            doAnswer(invocation -> {
                InputStream source = invocation.getArgument(1);
                assertArrayEquals(photo, source.readAllBytes());
                return null;
            }).when(archive).capture(any(UUID.class), any(InputStream.class));
            HandPhotos adapter = new HandPhotos("http://127.0.0.1:" + server.getAddress().getPort() + "/recognize", .85, archive);
            UUID oldWorkerSuccess = UUID.randomUUID();
            assertEquals(recognizedPhoto(), adapter.recognize(oldWorkerSuccess.toString(), "large", client));
            assertArrayEquals(photo, body.get());
            assertEquals(oldWorkerSuccess.toString(), requestId.get());
            assertEquals("application/json", accept.get());
            assertEquals("1", diagnostics.get());
            InOrder archiveOrder = inOrder(archive);
            archiveOrder.verify(archive).capture(eq(oldWorkerSuccess), any(InputStream.class));
            archiveOrder.verify(archive).recordRecognition(eq(oldWorkerSuccess), eq(Outcome.RECOGNIZED), contains("\"TS\":0.8"));
            String digest = "a".repeat(64);
            String completeResponse = new String(response.get(), StandardCharsets.US_ASCII).strip();
            completeResponse = completeResponse.substring(0, completeResponse.length() - 1) + """
                    ,"diagnostics":{"model_sha256":"%s","selected":["AS","TS","6S","4S","JD","9D","8D","5D","4D",
                    "KC","QC","JC","6C"],"detections":[{"card":"AS","score":0.96,"box":[1,2,3,4]}]}}
                    """.formatted(digest);
            response.set(completeResponse.getBytes(StandardCharsets.US_ASCII));
            UUID completeId = UUID.randomUUID();
            assertEquals(recognizedPhoto(), adapter.recognize(completeId.toString(), "large", client));
            archiveOrder.verify(archive).capture(eq(completeId), any(InputStream.class));
            archiveOrder.verify(archive).recordRecognition(eq(completeId), eq(Outcome.RECOGNIZED), contains("\"box\":[1,2,3,4]"));
            response.set("{\"hand\":\"AT64..J9854.KQJ6\",\"confidence\":{}}".getBytes(StandardCharsets.US_ASCII));
            UUID invalidId = UUID.randomUUID();
            assertThrows(HandPhotos.UnavailableException.class, () -> adapter.recognize(invalidId.toString(), "large", client));
            archiveOrder.verify(archive).capture(eq(invalidId), any(InputStream.class));
            archiveOrder.verify(archive).recordRecognition(eq(invalidId), eq(Outcome.FAILED), contains("worker_response_validation"));
            response.set(new byte[0]);
            status.set(422);
            cardCount.set("0");
            UUID zeroId = UUID.randomUUID();
            assertEquals(new HandPhotos.RejectedRecognition(OptionalInt.of(0)), adapter.recognize(zeroId.toString(), "large", client));
            archiveOrder.verify(archive).capture(eq(zeroId), any(InputStream.class));
            archiveOrder.verify(archive).recordRecognition(eq(zeroId), eq(Outcome.INCOMPLETE), contains("\"recognized_card_count\":0"));
            cardCount.set("12");
            UUID partialId = UUID.randomUUID();
            assertEquals(new HandPhotos.RejectedRecognition(OptionalInt.of(12)), adapter.recognize(partialId.toString(), "large", client));
            archiveOrder.verify(archive).capture(eq(partialId), any(InputStream.class));
            archiveOrder.verify(archive).recordRecognition(eq(partialId), eq(Outcome.INCOMPLETE), contains("\"recognized_card_count\":12"));
            cardCount.set(null);
            UUID rejectedId = UUID.randomUUID();
            assertEquals(new HandPhotos.RejectedRecognition(OptionalInt.empty()), adapter.recognize(rejectedId.toString(), "large", client));
            archiveOrder.verify(archive).capture(eq(rejectedId), any(InputStream.class));
            archiveOrder.verify(archive).recordRecognition(eq(rejectedId), eq(Outcome.FAILED), contains("\"http_status\":422"));
            reason.set("fewer_than_thirteen");
            cardCount.set("1");
            String incompleteResponse = """
                    {"diagnostics":{"model_sha256":"%s","selected":["AS"],
                    "detections":[{"card":"AS","score":0.96,"box":[1,2,3,4]}]}}
                    """.formatted(digest);
            response.set(incompleteResponse.getBytes(StandardCharsets.US_ASCII));
            UUID incompleteId = UUID.randomUUID();
            assertEquals(new HandPhotos.RejectedRecognition(OptionalInt.of(1)),
                    adapter.recognize(incompleteId.toString(), "large", client));
            archiveOrder.verify(archive).capture(eq(incompleteId), any(InputStream.class));
            archiveOrder.verify(archive).recordRecognition(eq(incompleteId), eq(Outcome.INCOMPLETE), contains("\"selected\":[\"AS\"]"));
            verifyNoMoreInteractions(archive);
        } finally {
            server.stop(0);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {3, 4 * 1024 * 1024 + 128})
    public void recognitionAdapterArchivesTheWholePhotoWhenItCannotCallTheWorker(int size) throws Exception {
        byte[] photo = new byte[size];
        photo[size - 1] = 9;
        File file = new File("large", "unique", (long) size, "photos/hand.jpg");
        when(client.execute(GetFile.builder().fileId("large").build())).thenReturn(file);
        when(client.downloadFileAsStream(file)).thenReturn(new ByteArrayInputStream(photo));
        HandPhotoArchive archive = mock(HandPhotoArchive.class);
        UUID requestId = UUID.randomUUID();
        doAnswer(invocation -> {
            InputStream source = invocation.getArgument(1);
            assertArrayEquals(photo, source.readAllBytes());
            return null;
        }).when(archive).capture(eq(requestId), any(InputStream.class));
        HandPhotos adapter = new HandPhotos("", .85, archive);

        String reason;
        if (size == 3) {
            assertThrows(HandPhotos.UnavailableException.class, () -> adapter.recognize(requestId.toString(), "large", client));
            reason = "worker_url_missing";
        } else {
            assertEquals(new HandPhotos.RejectedRecognition(OptionalInt.empty()), adapter.recognize(requestId.toString(), "large", client));
            reason = "download_too_large";
        }
        InOrder archiveOrder = inOrder(archive);
        archiveOrder.verify(archive).capture(eq(requestId), any(InputStream.class));
        archiveOrder.verify(archive).recordRecognition(eq(requestId), eq(Outcome.FAILED), contains(reason));
    }

    @Test
    public void captionPhotoWaitsForDirectionThenFailureAllowsTextRetry() throws Exception {
        when(service.getHandContext(user)).thenReturn(new BoardHandContextDto(tournament, "Турнир", false));
        UserSession session = new HandHandler(service, photos).handle(photo("/hand"), client, user).orElseThrow();
        session.handleMessage(message("1"), client);
        verifyNoInteractions(photos);
        Update side = callback(button(0));
        assertTrue(session.useBackgroundWorker(side));
        when(photos.recognize(anyString(), eq("large"), eq(client))).thenReturn(new HandPhotos.RejectedRecognition(OptionalInt.of(9)));
        assertFalse(session.handleMessage(side, client));
        assertTrue(lastMessage().getText().contains("Рука не распознана"));
        assertTrue(lastMessage().getText().contains("Распознано 9 из 13 карт."));
        verify(service, never()).setHand(any(), any(), anyInt(), any(), any(), any());
        assertTrue(session.handleMessage(message(HAND), client));
        ArgumentCaptor<String> requestId = ArgumentCaptor.forClass(String.class);
        verify(photos).recognize(requestId.capture(), eq("large"), eq(client));
        verify(photos).acceptCapture(requestId.getValue(), HAND);
    }

    @Test
    public void unavailableRecognitionAsksForTextAndLeavesTheDialogOpen() throws Exception {
        UserSession session = start(false);
        session.handleMessage(message("1"), client);
        session.handleMessage(callback(button(0)), client);
        when(photos.recognize(anyString(), eq("large"), eq(client))).thenThrow(new HandPhotos.UnavailableException());
        assertFalse(session.handleMessage(photo(null), client));
        assertTrue(lastMessage().getText().contains("Распознавание фото сейчас недоступно"));
        assertTrue(lastMessage().getText().contains("Введите карты текстом"));
        assertFalse(lastMessage().getText().contains("Рука не распознана"));
        verify(service, never()).setHand(any(), any(), anyInt(), any(), any(), any());
        assertTrue(session.handleMessage(message(HAND), client));
        ArgumentCaptor<String> requestId = ArgumentCaptor.forClass(String.class);
        verify(photos).recognize(requestId.capture(), eq("large"), eq(client));
        verify(photos).acceptCapture(requestId.getValue(), HAND);
    }

    @Test
    public void botRoutesPhotoCaptionAndSavesAfterExplicitConfirmation() throws Exception {
        UserIdentityService identity = mock(UserIdentityService.class);
        when(identity.resolve(any(), isNull())).thenReturn(Optional.of(user));
        when(service.getHandContext(user)).thenReturn(new BoardHandContextDto(tournament, "Турнир", false));
        when(photos.recognize(anyString(), eq("large"), eq(client))).thenReturn(recognizedPhoto());
        var sent = new CountDownLatch(1);
        when(client.execute(any(SendMessage.class))).thenAnswer(invocation -> {
            SendMessage response = invocation.getArgument(0);
            if (response.getText().contains("Распознанная рука")) sent.countDown();
            return null;
        });
        UserTournamentContextDto context = new UserTournamentContextDto(user, new TournamentContextDto(tournament, TournamentStatus.STARTED, false), null);
        when(identity.getTournamentContexts(any())).thenReturn(Map.of(
                new ExternalIdentity(IdentityProvider.TELEGRAM, "5000000001"), context));
        MainCommandHandler dispatcher = dispatcherForMenu(identity, true, TournamentCommandMenus::boardsMenu, new HandHandler(service, photos));
        var bot = new TelegramBotMainClass("test-token", dispatcher, new ExceptionHandler(), mock(TelegramCommandMenu.class), client);
        try {
            bot.consume(photo("/boards@BridgeTournamentBot"));
            bot.consume(menuAction(client, "number"));
            bot.consume(menuAction(client, "hand"));
            bot.consume(message("1"));
            bot.consume(callback(button(0)));
            assertTrue(sent.await(3, TimeUnit.SECONDS));
            verify(service, never()).setHand(any(), any(), anyInt(), any(), any(), any());
            bot.consume(callback(button(0)));
            verify(service).setHand(user, tournament, 1, Direction.N, HAND, null);
            bot.consume(message(HAND));
            verify(service, times(1)).setHand(user, tournament, 1, Direction.N, HAND, null);
        } finally {
            bot.notifyActiveSessionsBeforeShutdown();
        }
    }

    @Test
    public void conflictingPhotoShowsTheHandAndCanBeRetried() throws Exception {
        UserSession session = start(false);
        session.handleMessage(message("1"), client);
        session.handleMessage(callback(button(0)), client);
        when(photos.recognize(anyString(), eq("large"), eq(client))).thenReturn(recognizedPhoto());
        doThrow(new DomainValidationException("Повтор карты в другой руке"))
                .when(service).setHand(user, tournament, 1, Direction.N, HAND, null);
        assertFalse(session.handleMessage(photo(null), client));
        assertTrue(lastMessage().getText().contains("♠ A1064\n♥ —\n♦ J9854\n♣ KQJ6"));
        verify(service, never()).setHand(any(), any(), anyInt(), any(), any(), any());
        assertFalse(session.handleMessage(callback(button(0)), client));
        assertTrue(messages().anyMatch(msg -> msg.getText().contains("Рука не сохранена. Повтор карты")));
        assertTrue(lastMessage().getText().contains("Введите 13 карт"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    public void genuineConflictRequiresASeparateDecisionAfterTextOrPhoto(boolean photoInput) throws Exception {
        UserSession session = start(false);
        session.handleMessage(message("1"), client);
        when(service.getHandForEntry(user, tournament, 1, Direction.N)).thenReturn("existing-hand");
        session.handleMessage(callback(button(0)), client);
        assertTrue(lastMessage().getText().contains("Перезаписать?"));
        session.handleMessage(callback(button(0)), client);
        BoardHandConflictDto conflict = new BoardHandConflictDto(41, new DealDto(Map.of("E", "east", "W", "west")),
                Set.of(Direction.E, Direction.W));
        doThrow(new HandConflictConfirmationRequiredException(conflict))
                .when(service).setHand(user, tournament, 1, Direction.N, HAND, "existing-hand");
        if (photoInput) {
            when(photos.recognize(anyString(), eq("large"), eq(client))).thenReturn(recognizedPhoto());
            assertFalse(session.handleMessage(photo(null), client));
            assertTrue(lastMessage().getText().contains("Распознанная рука"));
            assertFalse(session.handleMessage(callback(button(0)), client));
        } else {
            assertFalse(session.handleMessage(message(HAND), client));
        }
        assertTrue(lastMessage().getText().contains("записанными руками E, W"));
        InlineKeyboardMarkup actions = (InlineKeyboardMarkup) lastMessage().getReplyMarkup();
        assertEquals(List.of("Отмена", "Очистить конфликтующие руки", "Очистить все руки"),
                actions.getKeyboard().stream().flatMap(List::stream).map(button -> button.getText()).toList());
        String selected = button(photoInput ? 2 : 1);
        assertTrue(session.handleMessage(callback(selected), client));
        assertTrue(session.handleMessage(callback(selected), client));
        BoardHandConflictDto.Resolution action = photoInput ? BoardHandConflictDto.Resolution.CLEAR_ALL
                : BoardHandConflictDto.Resolution.CLEAR_CONFLICTS;
        verify(service, times(1)).resolveHandConflict(user, tournament, 1, Direction.N, HAND, "existing-hand",
                new BoardHandConflictDto.Confirmation(conflict, action));
        assertTrue(lastMessage().getText().contains("сохранена"));
    }

    @Test
    public void cancellingAConflictNeverRequestsDeletion() throws Exception {
        UserSession session = start(false);
        session.handleMessage(message("1"), client);
        session.handleMessage(callback(button(0)), client);
        BoardHandConflictDto conflict = new BoardHandConflictDto(41, new DealDto(Map.of("E", HAND)), Set.of(Direction.E));
        doThrow(new HandConflictConfirmationRequiredException(conflict)).when(service).setHand(user, tournament, 1, Direction.N, HAND, null);
        assertFalse(session.handleMessage(message(HAND), client));
        String clear = button(1);
        assertTrue(session.handleMessage(callback(button(0)), client));
        assertTrue(session.handleMessage(callback(clear), client));
        verify(service, never()).resolveHandConflict(any(), any(), anyInt(), any(), any(), any(), any());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    public void clearDealUsesTheExplicitLookupModeBeforeMutating(boolean byId) throws Exception {
        BoardLookupMode mode = byId ? BoardLookupMode.INTERNAL_ID : BoardLookupMode.TOURNAMENT_NUMBER;
        DealClear target = new DealClear(byId ? null : tournament, 47, 47, List.of(tournament));
        when(service.prepareDealClear(user, 47, byId)).thenReturn(target);
        UserSession session = new ClearDealHandler(service).handle(message("/boards"), client, user, mode).orElseThrow();
        assertTrue(lastMessage().getText().contains(byId ? "внутренний ID" : "номер сдачи"));
        assertNull(lastMessage().getReplyMarkup());
        assertTrue(session.handleMessage(message("47"), client));
        assertTrue(lastMessage().getText().contains("Расклад и минимакс"));
        verify(service).prepareDealClear(user, 47, byId);
        verify(service).clearDeal(user, target);
        verifyNoMoreInteractions(service);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    public void clearSharedDealWarnsAndWaitsForConfirmation(boolean confirm) throws Exception {
        DealClear target = new DealClear(tournament, 144, 47, List.of(tournament, UUID.randomUUID()));
        when(service.prepareDealClear(user, 47, false)).thenReturn(target);
        UserSession session = new ClearDealHandler(service).handle(message("/boards"), client, user).orElseThrow();
        assertFalse(session.handleMessage(message("47"), client));
        assertTrue(lastMessage().getText().contains("во всех этих турнирах"));
        verify(service, never()).clearDeal(any(), any());
        assertTrue(session.handleMessage(callback(button(confirm ? 0 : 1)), client));
        verify(service, times(confirm ? 1 : 0)).clearDeal(user, target);
    }

    @Test
    public void handKeepsTheCaptionPhotoAndSelectedTournamentAcrossTheChoice() throws Exception {
        UUID directorTournament = UUID.randomUUID();
        when(service.getTournamentChoices(user)).thenReturn(List.of(new TournamentChoiceDto(tournament, "Клуб", false),
                new TournamentChoiceDto(directorTournament, "Кубок", true)));
        when(photos.recognize(anyString(), eq("large"), eq(client))).thenReturn(recognizedPhoto());
        UserSession session = new HandHandler(service, photos).handle(photo("/hand"), client, user).orElseThrow();
        String selection = button(1);
        Update foreign = callback(selection);
        foreign.getCallbackQuery().setFrom(new User(42L, "Другой", false));
        assertFalse(session.handleMessage(foreign, client));
        assertFalse(session.handleMessage(callback(selection), client));
        assertTrue(lastMessage().getText().contains("Кубок"));
        assertFalse(session.handleMessage(message("1"), client));
        Update side = callback(button(0));
        assertTrue(session.useBackgroundWorker(side));
        assertFalse(session.handleMessage(side, client));
        assertTrue(session.handleMessage(callback(button(0)), client));
        verify(service).setHand(user, directorTournament, 1, Direction.N, HAND, null);
        verify(service, never()).getHandContext(user);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void restoreHandUsesTheLookupModeFromTheMenu(boolean byId) throws Exception {
        when(service.getHandContext(user)).thenReturn(new BoardHandContextDto(tournament, "Турнир", false));
        BoardHandResultDto restored = new BoardHandResultDto(Direction.W, HAND);
        when(service.restoreHand(user, tournament, 47)).thenReturn(restored);
        when(service.restoreHand(user, 47)).thenReturn(restored);
        BoardLookupMode mode = byId ? BoardLookupMode.INTERNAL_ID : BoardLookupMode.TOURNAMENT_NUMBER;
        UserSession session = new RestoreHandHandler(service).handle(message("/boards"), client, user, mode).orElseThrow();
        assertTrue(lastMessage().getText().contains(byId ? "Введите внутренний ID" : "Введите номер сдачи"));
        assertNull(lastMessage().getReplyMarkup());
        assertTrue(session.handleMessage(message("47"), client));
        assertTrue(lastMessage().getText().contains(byId ? "Рука W сдачи с ID 47" : "Рука W сдачи 47"));
        if (byId) verify(service).restoreHand(user, 47);
        else verify(service).restoreHand(user, tournament, 47);
    }

    @Test
    public void invalidHandCanBeRetried() throws Exception {
        UserSession session = start(false);
        session.handleMessage(message("1"), client);
        session.handleMessage(callback(button(1)), client);
        doThrow(new DomainValidationException("13 карт"))
                .when(service).setHand(user, tournament, 1, Direction.E, "bad", null);
        assertThrows(DomainValidationException.class, () -> session.handleMessage(message("bad"), client));
        assertTrue(session.handleMessage(message(HAND), client));
    }

    @Test
    public void internalIdModePreservesOverwriteConfirmation() throws Exception {
        UserSession session = new HandHandler(service, photos)
                .handle(message("/boards"), client, user, BoardLookupMode.INTERNAL_ID).orElseThrow();
        assertTrue(lastMessage().getText().contains("внутренний ID"));
        assertNull(lastMessage().getReplyMarkup());
        verifyNoInteractions(service);
        assertFalse(session.handleMessage(message("bad"), client));
        when(service.getHandForEntry(user, 47, Direction.N)).thenReturn("old-hand");
        session.handleMessage(message("47"), client);
        session.handleMessage(callback(button(0)), client);
        assertTrue(lastMessage().getText().contains("old-hand"));
        session.handleMessage(callback(button(0)), client);
        assertTrue(session.handleMessage(message(HAND), client));
        verify(service).setHand(user, 47, Direction.N, HAND, "old-hand");
        verify(service, never()).setHand(any(), any(), anyInt(), any(), any(), any());
    }

    private UserSession start(boolean directorFallback) throws Exception {
        when(service.getHandContext(user)).thenReturn(new BoardHandContextDto(tournament, "Турнир для теста", directorFallback));
        return new HandHandler(service, photos).handle(message("/hand"), client, user).orElseThrow();
    }

    private Update photo(String caption) {
        Update update = message(null);
        update.getMessage().setCaption(caption);
        update.getMessage().setPhoto(List.of(
                PhotoSize.builder().fileId("large").fileUniqueId("large").width(720).height(1280).build(),
                PhotoSize.builder().fileId("small").fileUniqueId("small").width(180).height(320).build()));
        return update;
    }

    private HandPhotos.Recognition recognizedPhoto() {
        Hand hand = Hand.fromPbn(HAND);
        var scores = new HashMap<Card, Double>();
        hand.cards().forEach(card -> scores.put(card, .96));
        scores.put(new Card("s10"), .80);
        scores.put(new Card("cK"), .84);
        scores.put(new Card("d4"), .85);
        return new HandPhotos.Recognition(hand, Map.copyOf(scores));
    }

    private String button(int index) {
        return ((InlineKeyboardMarkup) lastMessage().getReplyMarkup()).getKeyboard().stream().flatMap(List::stream)
                .skip(index).findFirst().orElseThrow().getCallbackData();
    }

    private Update photoCallback(String value) {
        Update update = callback(value);
        ((Message) update.getCallbackQuery().getMessage()).setMessageId(71);
        return update;
    }

    private String editButton(String text) {
        return lastEdit().getReplyMarkup().getKeyboard().stream().flatMap(List::stream)
                .filter(button -> button.getText().equals(text)).findFirst().orElseThrow().getCallbackData();
    }

    private EditMessageText lastEdit() {
        EditMessageText result = mockingDetails(client).getInvocations().stream().map(call -> call.getArgument(0))
                .filter(EditMessageText.class::isInstance).map(EditMessageText.class::cast)
                .reduce((first, second) -> second).orElseThrow();
        assertEquals(71, result.getMessageId());
        return result;
    }

    private SendMessage lastMessage() {
        return messages().reduce((first, second) -> second).orElseThrow();
    }

    private Stream<SendMessage> messages() {
        return mockingDetails(client).getInvocations().stream().map(call -> call.getArgument(0))
                .filter(SendMessage.class::isInstance).map(SendMessage.class::cast);
    }
}
