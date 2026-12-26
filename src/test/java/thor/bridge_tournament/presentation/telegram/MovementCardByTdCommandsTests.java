package thor.bridge_tournament.presentation.telegram;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.mockito.ArgumentCaptor;
import org.telegram.telegrambots.meta.api.methods.send.SendDocument;
import thor.bridge_tournament.core.port.dto.UserTournamentContextDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentContextDto;
import thor.bridge_tournament.presentation.telegram.handler.TournamentCommandMenus;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.domain.board.PairSide;
import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.domain.movement.ScheduledBoard;
import thor.bridge_tournament.core.domain.movement.ScheduledBoard.Placement;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.movement.PairMovementEntryDto;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentPlayers;
import thor.bridge_tournament.core.port.input.MovementService;
import thor.bridge_tournament.core.port.input.TournamentScheduleService;
import thor.bridge_tournament.core.port.input.TournamentScheduleService.PairSwap;
import thor.bridge_tournament.core.port.input.TournamentScheduleService.Schedule;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.presentation.html.HtmlMovementCreator;
import thor.bridge_tournament.presentation.telegram.handler.GetMovementCardByTdHandler;
import thor.bridge_tournament.presentation.telegram.handler.MainCommandHandler;
import thor.bridge_tournament.presentation.telegram.handler.TournamentScheduleCommands;
import thor.bridge_tournament.presentation.telegram.handler.ViewTournamentMovementHandler;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.dispatcherForMenu;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.menuAction;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.message;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.callback;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.selectionButton;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.selectionButtons;

public class MovementCardByTdCommandsTests {
    private final UserDto td = user("director");
    private final UserDto player = user("player");
    private final MovementService movements = mock(MovementService.class);
    private final TournamentService tournaments = mock(TournamentService.class);
    private final TelegramClient client = mock(TelegramClient.class);

    @BeforeEach
    public void defaults() {
        when(tournaments.getTds(td.id())).thenReturn(List.of(td));
        when(tournaments.getAllPlayers(td.id())).thenReturn(new TournamentPlayers(List.of(),
                List.of(new PairDto(UUID.randomUUID(), player, user("partner")))));
        when(movements.getMovementCardByTd(td.id(), player.id())).thenReturn(List.of(
                new PairMovementEntryDto(1, null, 3, List.of(1, 2), PairSide.EW)));
    }

    @Test
    public void resolvesCommandAuthorAsDirectorAndButtonUuidAsTargetPlayer() throws Exception {
        UserIdentityService identities = mock(UserIdentityService.class);
        when(identities.resolve(new ExternalIdentity(IdentityProvider.TELEGRAM, "5000000001"), null)).thenReturn(Optional.of(td.id()));
        UserTournamentContextDto context = new UserTournamentContextDto(td.id(), null,
                new TournamentContextDto(UUID.randomUUID(), TournamentStatus.STARTED, true));
        when(identities.getTournamentContexts(any())).thenReturn(java.util.Map.of(
                new ExternalIdentity(IdentityProvider.TELEGRAM, "5000000001"), context));
        MainCommandHandler dispatcher = dispatcherForMenu(identities, TournamentCommandMenus::tournamentMenu, handler());
        UserSession session = TournamentCommandsTests.openDirectorSection(dispatcher, client, TournamentMenu.DIRECTOR_MOVEMENT);
        assertFalse(session.handleMessage(menuAction(client, "movementcardbytd"), client));
        assertTrue(selectionButtons(client).stream().noneMatch(button -> "Отмена".equals(button.getText())));
        verifyNoInteractions(movements);
        assertTrue(session.handleMessage(callback(selectionButton(client, ":user:" + player.id())), client));
        verify(movements).getMovementCardByTd(td.id(), player.id());
        verify(movements, never()).getMovementCard(any());
        String reply = replies().getLast().getText();
        assertTrue(reply.contains("Карточка движения пары игрока @player"));
        assertTrue(reply.contains("Тур 1, стол 4, ось EW"));
        assertTrue(reply.contains("Сдачи: 1, 2"));
    }

    @Test
    public void directorSwapsTwoPairsOnlyAfterConfirmingWarningsInTheMovementMenu() throws Exception {
        UUID tournament = UUID.randomUUID();
        UserIdentityService identities = mock(UserIdentityService.class);
        ExternalIdentity identity = new ExternalIdentity(IdentityProvider.TELEGRAM, "5000000001");
        when(identities.resolve(identity, null)).thenReturn(Optional.of(td.id()));
        when(identities.getTournamentContexts(any())).thenReturn(Map.of(identity, new UserTournamentContextDto(td.id(), null,
                new TournamentContextDto(tournament, TournamentStatus.STARTED, true))));
        PairDto ns = new PairDto(UUID.randomUUID(), player, user("south"));
        PairDto ew = new PairDto(UUID.randomUUID(), user("east"), user("west"));
        ScheduledBoard board = board(3, 1, 0, ns, ew, true, false);
        TournamentScheduleService schedules = mock(TournamentScheduleService.class);
        when(schedules.schedule(td.id())).thenReturn(new Schedule(tournament, "Клуб", List.of(ns, ew), List.of(ns, ew), List.of(board)));
        String warning = "Проверьте ответные столы.";
        PairSwap swap = new PairSwap(tournament, ns, ew, List.of(board), List.of(new Placement(3, 1, 0, ew.id(), ns.id(), true)),
                0, List.of(warning));
        when(schedules.planPairSwap(td.id(), tournament, ns.id(), ew.id())).thenReturn(swap);
        MainCommandHandler dispatcher = dispatcherForMenu(identities, TournamentCommandMenus::tournamentMenu,
                new TournamentScheduleCommands().swapPairs(schedules));
        UserSession session = TournamentCommandsTests.openDirectorSection(dispatcher, client, TournamentMenu.DIRECTOR_MOVEMENT);
        assertFalse(session.handleMessage(menuAction(client, "swappairs"), client));
        assertFalse(session.handleMessage(callback(selectionButton(client, ":pair:" + ns.id())), client));
        assertFalse(session.handleMessage(callback(selectionButton(client, ":pair:" + ew.id())), client));
        assertTrue(replies().getLast().getText().contains(warning));
        verify(schedules, never()).swapPairs(any(), any());
        assertTrue(session.handleMessage(callback(selectionButton(client, ":schedule:confirm")), client));
        verify(schedules).swapPairs(td.id(), swap);
    }

    @Test
    public void directorGetsAnHtmlMovementWithRangesAndDistinctAxesAtTheSameTable() throws Exception {
        UserIdentityService identities = mock(UserIdentityService.class);
        ExternalIdentity identity = new ExternalIdentity(IdentityProvider.TELEGRAM, "5000000001");
        UUID tournament = UUID.randomUUID();
        when(identities.resolve(identity, null)).thenReturn(Optional.of(td.id()));
        when(identities.getTournamentContexts(any())).thenReturn(Map.of(identity, new UserTournamentContextDto(td.id(), null,
                new TournamentContextDto(tournament, TournamentStatus.FINISHED, true))));
        PairDto ns = new PairDto(UUID.randomUUID(), new UserDto(UUID.randomUUID(), null, "Анна", "Иванова", 5d), player);
        PairDto ew = new PairDto(UUID.randomUUID(), new UserDto(UUID.randomUUID(), null, "Олег", "Сидоров", 5d), user("partner"));
        TournamentScheduleService schedules = mock(TournamentScheduleService.class);
        when(schedules.schedule(td.id())).thenReturn(new Schedule(tournament, "Клуб <декабрь>", List.of(ns, ew), List.of(ns, ew),
                List.of(board(9, 2, 1, ns, ew, true, false), board(4, 1, 0, ns, ew, false, false),
                        board(2, 1, 0, ns, ew, false, true), board(1, 1, 0, ns, ew, false, false),
                        board(3, 1, 0, ew, ns, false, false), board(99, 0, 0, ew, ns, false, false))));
        MainCommandHandler dispatcher = dispatcherForMenu(identities, TournamentCommandMenus::tournamentMenu,
                new ViewTournamentMovementHandler(schedules, new HtmlMovementCreator()));
        UserSession session = TournamentCommandsTests.openDirectorSection(dispatcher, client, TournamentMenu.DIRECTOR_MOVEMENT);
        assertTrue(session.handleMessage(menuAction(client, "viewmovementbytd"), client));

        ArgumentCaptor<SendDocument> sent = ArgumentCaptor.forClass(SendDocument.class);
        verify(client).execute(sent.capture());
        assertEquals("tournament-movement.html", sent.getValue().getDocument().getMediaName());
        String html = new String(sent.getValue().getDocument().getNewMediaStream().readAllBytes(), StandardCharsets.UTF_8);
        Document document = Jsoup.parse(html);
        assertEquals("Турнир: Клуб <декабрь>", document.select("header p").text());
        assertEquals(List.of("#round-1", "#round-2"), document.select("nav a").eachAttr("href"));
        assertEquals(List.of("Стол", "NS", "EW", "Сдачи"), document.select("#round-1 thead th").eachText());
        List<Element> firstRound = document.select("#round-1 tbody tr");
        assertEquals(2, firstRound.size());
        assertEquals(List.of("1–2, 4", "3"), document.select("#round-1 .boards").stream().map(Element::ownText).toList());
        assertEquals("Сняты: 2", document.select("#round-1 .boards small").text());
        assertTrue(firstRound.getFirst().child(1).text().contains("Иванова Анна"));
        assertTrue(firstRound.getLast().child(1).text().contains("Сидоров Олег"));
        assertEquals("2", document.selectFirst("#round-2 tbody th").ownText());
        assertEquals("Команд.", document.select("#round-2 tbody th small").text());
        assertTrue(document.select("#round-0").isEmpty());
        verify(schedules).schedule(td.id());
    }

    private ScheduledBoard board(int number, int round, int table, PairDto ns, PairDto ew, boolean team, boolean withdrawn) {
        return new ScheduledBoard(new Placement(number, round, table, ns.id(), ew.id(), team), UUID.randomUUID(),
                null, null, null, withdrawn, List.of());
    }

    @Test
    public void ignoresTextAndForgedButtonForPlayerOutsideDirectorsTournament() throws Exception {
        UserDto outsider = user("outsider");
        UserSession session = handler().handle(message("/movementcardbytd"), client, td.id()).orElseThrow();
        assertFalse(session.handleMessage(message("missing"), client));
        String valid = selectionButton(client, ":user:" + player.id());
        assertFalse(session.handleMessage(callback(valid.replace(player.id().toString(), outsider.id().toString())), client));
        verifyNoInteractions(movements);
        assertTrue(session.handleMessage(callback(valid), client));
        verify(movements).getMovementCardByTd(td.id(), player.id());
    }

    @Test
    public void tournamentPlayerPaginationRejectsOldPageButtonsAndSelectsUserWithoutUsername() throws Exception {
        List<UserDto> players = java.util.stream.IntStream.range(0, 20)
                .mapToObj(i -> new UserDto(UUID.randomUUID(), null, "Игрок %02d".formatted(i), null, 5d)).toList();
        when(tournaments.getAllPlayers(td.id())).thenReturn(new TournamentPlayers(players, List.of()));
        when(movements.getMovementCardByTd(td.id(), players.get(12).id())).thenReturn(List.of());
        UserSession session = handler().handle(message("/movementcardbytd"), client, td.id()).orElseThrow();
        String oldPageChoice = selectionButton(client, ":user:" + players.getFirst().id());
        assertFalse(session.handleMessage(callback(selectionButton(client, ":page:1")), client));
        assertFalse(session.handleMessage(callback(oldPageChoice), client));
        verifyNoInteractions(movements);
        assertTrue(selectionButtons(client).stream().allMatch(button -> button.getCallbackData().getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= 64));
        assertTrue(session.handleMessage(callback(selectionButton(client, ":user:" + players.get(12).id())), client));
        verify(movements).getMovementCardByTd(td.id(), players.get(12).id());
    }

    @Test
    public void emptyTournamentShowsTheCancelCommandWithoutAnEmptyKeyboard() throws Exception {
        when(tournaments.getAllPlayers(td.id())).thenReturn(new TournamentPlayers(List.of(), List.of()));
        handler().handle(message("/movementcardbytd"), client, td.id()).orElseThrow();
        assertTrue(replies().getLast().getText().contains("Нет доступных игроков"));
        assertFalse(replies().getLast().getText().contains("из 0"));
        assertTrue(replies().getLast().getText().contains("/cancel"));
        assertNull(replies().getLast().getReplyMarkup());
        verifyNoInteractions(movements);
    }

    private GetMovementCardByTdHandler handler() { return new GetMovementCardByTdHandler(movements, tournaments); }

    private UserDto user(String username) { return new UserDto(UUID.randomUUID(), username, null, null, 5d); }

    private List<SendMessage> replies() {
        return mockingDetails(client).getInvocations().stream().map(invocation -> invocation.getArgument(0))
                .filter(SendMessage.class::isInstance).map(SendMessage.class::cast).toList();
    }
}
