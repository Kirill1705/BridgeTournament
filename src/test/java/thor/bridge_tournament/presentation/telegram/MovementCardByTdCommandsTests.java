package thor.bridge_tournament.presentation.telegram;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.exception.TournamentNotFoundException;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.movement.PairMovementEntryDto;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentPlayers;
import thor.bridge_tournament.core.port.input.MovementService;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.presentation.telegram.handler.GetMovementCardByTdHandler;
import thor.bridge_tournament.presentation.telegram.handler.MainCommandHandler;

import java.util.Optional;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.message;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.callback;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.selectionButton;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.selectionButtons;

class MovementCardByTdCommandsTests {
    private final UserDto td = user("director");
    private final UserDto player = user("player");
    private final MovementService movements = mock(MovementService.class);
    private final TournamentService tournaments = mock(TournamentService.class);
    private final TelegramClient client = mock(TelegramClient.class);

    @BeforeEach
    void defaults() {
        when(tournaments.getTds(td.id())).thenReturn(List.of(td));
        when(tournaments.getAllPlayers(td.id())).thenReturn(new TournamentPlayers(List.of(),
                List.of(new PairDto(UUID.randomUUID(), player, user("partner")))));
        when(movements.getMovementCardByTd(td.id(), player.id())).thenReturn(List.of(
                new PairMovementEntryDto(1, null, 3, List.of(1, 2))));
    }

    @Test
    void resolvesCommandAuthorAsDirectorAndButtonUuidAsTargetPlayer() throws Exception {
        var identities = mock(UserIdentityService.class);
        when(identities.resolve(new ExternalIdentity(IdentityProvider.TELEGRAM, "5000000001"), null)).thenReturn(Optional.of(td.id()));
        var dispatcher = new MainCommandHandler(List.of(handler()), identities);
        var session = dispatcher.handle(message("/movementcardbytd"), client, "movementcardbytd").orElseThrow();
        verifyNoInteractions(movements);
        assertTrue(session.handleMessage(callback(selectionButton(client, ":user:" + player.id())), client));
        verify(movements).getMovementCardByTd(td.id(), player.id());
        verify(movements, never()).getMovementCard(any());
        var reply = replies().getLast().getText();
        assertTrue(reply.contains("Карточка движения пары игрока @player"));
        assertTrue(reply.contains("Тур 1, стол 3"));
        assertTrue(reply.contains("Сдачи: 1, 2"));
    }

    @Test
    void ignoresTextAndForgedButtonForPlayerOutsideDirectorsTournament() throws Exception {
        var outsider = user("outsider");
        var session = handler().handle(message("/movementcardbytd"), client, td.id()).orElseThrow();
        assertFalse(session.handleMessage(message("missing"), client));
        var valid = selectionButton(client, ":user:" + player.id());
        assertFalse(session.handleMessage(callback(valid.replace(player.id().toString(), outsider.id().toString())), client));
        verifyNoInteractions(movements);
        assertTrue(session.handleMessage(callback(valid), client));
        verify(movements).getMovementCardByTd(td.id(), player.id());
    }

    @Test
    void anotherUsersReplyInSameChatCannotSelectAPlayerForDirector() throws Exception {
        var session = handler().handle(message("/movementcardbytd"), client, td.id()).orElseThrow();
        var choice = selectionButton(client, ":user:" + player.id());
        var foreign = callback(choice);
        foreign.getCallbackQuery().setFrom(new User(5_000_000_002L, "Other sender", false));
        assertFalse(session.handleMessage(foreign, client));
        verifyNoInteractions(movements);
        assertTrue(session.handleMessage(callback(choice), client));
    }

    @Test
    void userWithoutCurrentDirectorTournamentCannotStartCommand() {
        when(tournaments.getTds(player.id())).thenThrow(new TournamentNotFoundException(player.id()));
        assertThrows(TournamentNotFoundException.class, () -> handler().handle(message("/movementcardbytd"), client, player.id()));
        verifyNoInteractions(movements, client);
    }

    @Test
    void tournamentPlayerPaginationRejectsOldPageButtonsAndSelectsUserWithoutUsername() throws Exception {
        var players = java.util.stream.IntStream.range(0, 20)
                .mapToObj(i -> new UserDto(UUID.randomUUID(), null, "Игрок %02d".formatted(i), null, 5d)).toList();
        when(tournaments.getAllPlayers(td.id())).thenReturn(new TournamentPlayers(players, List.of()));
        when(movements.getMovementCardByTd(td.id(), players.get(12).id())).thenReturn(List.of());
        var session = handler().handle(message("/movementcardbytd"), client, td.id()).orElseThrow();
        String oldPageChoice = selectionButton(client, ":user:" + players.getFirst().id());
        assertFalse(session.handleMessage(callback(selectionButton(client, ":page:1")), client));
        assertFalse(session.handleMessage(callback(oldPageChoice), client));
        verifyNoInteractions(movements);
        assertTrue(selectionButtons(client).stream().allMatch(button -> button.getCallbackData().getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= 64));
        assertTrue(session.handleMessage(callback(selectionButton(client, ":user:" + players.get(12).id())), client));
        verify(movements).getMovementCardByTd(td.id(), players.get(12).id());
    }

    @Test
    void emptyTournamentOffersCancellationWithoutInvalidPageNumber() throws Exception {
        when(tournaments.getAllPlayers(td.id())).thenReturn(new TournamentPlayers(List.of(), List.of()));
        var session = handler().handle(message("/movementcardbytd"), client, td.id()).orElseThrow();
        assertTrue(replies().getLast().getText().contains("Нет доступных игроков"));
        assertFalse(replies().getLast().getText().contains("из 0"));
        assertTrue(session.handleMessage(callback(selectionButton(client, ":cancel")), client));
        verifyNoInteractions(movements);
    }

    private GetMovementCardByTdHandler handler() { return new GetMovementCardByTdHandler(movements, tournaments); }

    private UserDto user(String username) { return new UserDto(UUID.randomUUID(), username, null, null, 5d); }

    private List<SendMessage> replies() {
        return mockingDetails(client).getInvocations().stream().map(invocation -> invocation.getArgument(0))
                .filter(SendMessage.class::isInstance).map(SendMessage.class::cast).toList();
    }
}
