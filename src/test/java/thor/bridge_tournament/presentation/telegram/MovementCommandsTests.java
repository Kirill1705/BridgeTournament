package thor.bridge_tournament.presentation.telegram;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.domain.board.PairSide;
import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.movement.PairMovementEntryDto;
import thor.bridge_tournament.core.port.dto.movement.PairMovementNextRoundInfo;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.input.MovementService;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.presentation.telegram.handler.GetMovementCardHandler;
import thor.bridge_tournament.presentation.telegram.handler.GetMovementNextRoundHandler;
import thor.bridge_tournament.presentation.telegram.handler.MainCommandHandler;

import java.util.Optional;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.message;

public class MovementCommandsTests {
    private final MovementService movements = mock(MovementService.class);
    private final TelegramClient client = mock(TelegramClient.class);
    private final PairDto opponents = new PairDto(UUID.randomUUID(),
            new UserDto(UUID.randomUUID(), "opponent1", "Анна", "Иванова", 5d),
            new UserDto(UUID.randomUUID(), "opponent2", null, null, 5d));

    @ParameterizedTest
    @ValueSource(strings = {"movementcard", "nextround"})
    public void commandsUseEachSendersInternalUuidInSameChatAndIgnoreAnotherUsername(String command) throws Exception {
        UUID firstId = UUID.randomUUID();
        UUID secondId = UUID.randomUUID();
        UserIdentityService identities = mock(UserIdentityService.class);
        when(identities.resolve(new ExternalIdentity(IdentityProvider.TELEGRAM, "5000000001"), null)).thenReturn(Optional.of(firstId));
        when(identities.resolve(new ExternalIdentity(IdentityProvider.TELEGRAM, "5000000002"), null)).thenReturn(Optional.of(secondId));
        PairMovementEntryDto meeting = new PairMovementEntryDto(2, opponents, 0, List.of(8, 7), PairSide.EW);
        PairMovementEntryDto otherMeeting = new PairMovementEntryDto(1, null, 4, List.of(2, 1), PairSide.NS);
        when(movements.getMovementCard(firstId)).thenReturn(List.of(meeting));
        when(movements.getMovementCard(secondId)).thenReturn(List.of(otherMeeting));
        when(movements.getMovementNextRound(firstId)).thenReturn(new PairMovementNextRoundInfo(meeting, List.of(8)));
        when(movements.getMovementNextRound(secondId)).thenReturn(new PairMovementNextRoundInfo(otherMeeting, List.of(1)));
        var dispatcher = new MainCommandHandler(List.of(new GetMovementCardHandler(movements), new GetMovementNextRoundHandler(movements)), identities);
        String text = command.toUpperCase(java.util.Locale.ROOT) + "@BridgeTournamentBot @another_player";
        Update firstUpdate = message("/" + text);
        Update secondUpdate = message("/" + text);
        secondUpdate.getMessage().setFrom(new User(5_000_000_002L, "Second player", false));

        assertTrue(dispatcher.handle(firstUpdate, client, text).isEmpty());
        assertTrue(dispatcher.handle(secondUpdate, client, text).isEmpty());

        List<SendMessage> replies = replies();
        assertEquals(2, replies.size());
        assertTrue(replies.getFirst().getText().contains("Тур 2, стол 1, ось EW"));
        assertTrue(replies.getFirst().getText().contains("Анна Иванова (@opponent1) — @opponent2"));
        assertTrue(replies.getFirst().getText().contains("Сдачи: 7, 8"));
        assertTrue(replies.getLast().getText().contains("Тур 1, стол 5, ось NS"));
        assertTrue(replies.getLast().getText().contains("Соперники: нет"));
        assertTrue(replies.stream().allMatch(reply -> "100".equals(reply.getChatId()) && reply.getParseMode() == null));
        if (command.equals("movementcard")) {
            verify(movements).getMovementCard(firstId);
            verify(movements).getMovementCard(secondId);
            verify(movements, never()).getMovementNextRound(any());
        } else {
            verify(movements).getMovementNextRound(firstId);
            verify(movements).getMovementNextRound(secondId);
            verify(movements, never()).getMovementCard(any());
            assertTrue(replies.getFirst().getText().contains("Осталось записать: 8"));
            assertTrue(replies.getFirst().getText().contains("/addtournamententry"));
        }
    }

    @Test
    public void emptyCardIsExplainedWithoutStartingASession() throws Exception {
        UUID playerId = UUID.randomUUID();
        when(movements.getMovementCard(playerId)).thenReturn(List.of());
        assertTrue(new GetMovementCardHandler(movements).handle(message("/movementcard"), client, playerId).isEmpty());
        assertTrue(replies().getFirst().getText().contains("В расписании пока нет встреч вашей пары"));
    }

    @Test
    public void nextRoundAfterRegularScheduleListsDeferredMeetingsAndTheirOpponents() throws Exception {
        TournamentMessages.movementNextRound(client, 100L, new PairMovementNextRoundInfo(null, List.of(2, 8), List.of(
                new PairMovementEntryDto(1, opponents, 3, List.of(2), PairSide.NS),
                new PairMovementEntryDto(4, opponents, 1, List.of(8), PairSide.EW))));
        String text = replies().getFirst().getText();
        assertTrue(text.contains("Основное расписание пройдено"));
        assertTrue(text.contains("Тур 1, стол 4, ось NS"));
        assertTrue(text.contains("Тур 4, стол 2, ось EW"));
        assertTrue(text.contains("Сдачи: 2"));
        assertTrue(text.contains("Сдачи: 8"));
        assertTrue(text.contains("Соперники: Анна Иванова (@opponent1)"));
        assertTrue(text.contains("/addtournamententry"));
    }

    @Test
    public void restHasNoTableOpponentsOrInventedBoards() throws Exception {
        TournamentMessages.movementCard(client, 100L, List.of(PairMovementEntryDto.rest(3)));
        String text = replies().getFirst().getText();
        assertTrue(text.contains("Тур 3 — отдых"));
        assertFalse(text.contains("стол"));
        assertFalse(text.contains("ось"));
        assertFalse(text.contains("Соперники:"));
        assertFalse(text.contains("Сдачи:"));
    }

    @Test
    public void longCardIsSortedAndSplitWithoutLosingMeetings() throws Exception {
        List<PairMovementEntryDto> card = IntStream.rangeClosed(1, 100).mapToObj(round ->
                new PairMovementEntryDto(round, opponents, round - 1, List.of(2 * round, 2 * round - 1), PairSide.NS)).toList().reversed();
        TournamentMessages.movementCard(client, 100L, card);
        List<SendMessage> replies = replies();
        assertTrue(replies.size() > 1);
        assertTrue(replies.stream().allMatch(reply -> reply.getText().length() <= 4096));
        String text = replies.stream().map(SendMessage::getText).collect(java.util.stream.Collectors.joining("\n"));
        assertTrue(text.indexOf("Тур 1, стол 1") < text.indexOf("Тур 2, стол 2"));
        for (int round = 1; round <= 100; round++) {
            assertEquals(1, text.split("Тур " + round + ", стол " + round + ", ось NS\n", -1).length - 1);
        }
    }

    private List<SendMessage> replies() {
        return mockingDetails(client).getInvocations().stream().map(invocation -> invocation.getArgument(0))
                .filter(SendMessage.class::isInstance).map(SendMessage.class::cast).toList();
    }
}
