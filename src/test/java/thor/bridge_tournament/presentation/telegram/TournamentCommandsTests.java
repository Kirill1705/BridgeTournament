package thor.bridge_tournament.presentation.telegram;

import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.api.objects.chat.Chat;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import org.mockito.ArgumentCaptor;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentPlayers;
import thor.bridge_tournament.core.port.dto.tournament.TournamentStartOptionsDto;
import thor.bridge_tournament.core.port.dto.tournament.TeamTournamentStartDto;
import thor.bridge_tournament.core.port.dto.tournament.CurrentTournamentsDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentSummaryDto;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.input.UserService;
import thor.bridge_tournament.presentation.telegram.handler.*;
import thor.bridge_tournament.presentation.telegram.handler.CommandHandler;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

public class TournamentCommandsTests {
    @ParameterizedTest
    @ValueSource(strings = {"button", "username", "surname"})
    public void changePlayerSelectsCurrentParticipantAndLooksUpExternalReplacement(String input) throws Exception {
        var participants = new TournamentPlayers(List.of(alice), List.of());
        when(tournaments.getAllPlayers(ownerId)).thenReturn(participants);
        var tournament = new TournamentDto(UUID.randomUUID(), ownerId, List.of(ownerId), "MP", null, null,
                "Замена", TournamentStatus.PRELIMINARY_RESULTS, false);
        when(tournaments.getCurrentTournaments(ownerId)).thenReturn(new CurrentTournamentsDto(null,
                new CurrentTournamentsDto.TournamentDetails(tournament, participants)));
        UserSession session = new ChangeTournamentPlayerHandler(tournaments, users)
                .handle(message("/changeplayer"), client, ownerId).orElseThrow();
        String oldButton = userButton(alice);
        assertFalse(buttons().stream().anyMatch(button -> button.getCallbackData().endsWith(bob.id().toString())));
        if (input.equals("surname")) {
            assertFalse(session.handleMessage(message(alice.surname()), client));
            assertFalse(session.handleMessage(callback(userButton(alice)), client));
        } else {
            assertFalse(session.handleMessage(input.equals("button") ? callback(oldButton) : message("@same_username"), client));
        }
        assertTrue(lastMessage().getText().contains("Укажите нового игрока"));
        assertFalse(session.handleMessage(callback(oldButton), client));
        assertFalse(session.handleMessage(message(bob.surname()), client));
        assertTrue(session.handleMessage(callback(userButton(bob)), client));
        verify(tournaments).changePlayer(ownerId, alice.id(), bob.id());
        assertTrue(lastMessage().getText().contains("Игрок заменён"));
        assertFalse(TelegramCommandMenu.commandNames(new thor.bridge_tournament.core.port.dto.UserTournamentContextDto(ownerId,
                null, new thor.bridge_tournament.core.port.dto.tournament.TournamentContextDto(tournament.id(),
                TournamentStatus.PRELIMINARY_RESULTS, false))).contains(TelegramCommand.CHANGE_PLAYER));
    }

    private final UUID ownerId = UUID.randomUUID();
    private final UserDto owner = new UserDto(ownerId, "owner", "Судья", "Орлов", 1.0);
    private final UserDto alice = new UserDto(UUID.randomUUID(), "same_username", "Анна", "Иванова", 2.0);
    private final UserDto bob = new UserDto(UUID.randomUUID(), "same_username", "Борис", "Петров", 3.0);
    private final TournamentService tournaments = mock(TournamentService.class);
    private final UserService users = mock(UserService.class);
    private final TelegramClient client = mock(TelegramClient.class);

    @BeforeEach
    public void defaults() {
        when(users.getAllPlayers()).thenReturn(List.of(owner, bob, alice));
        when(users.findByUsername(eq(IdentityProvider.TELEGRAM), anyString())).thenAnswer(invocation -> {
            String username = invocation.getArgument(1);
            return users.getAllPlayers().stream().filter(user -> user.username() != null && !username.isBlank()
                    && user.username().equalsIgnoreCase(username)).toList();
        });
        when(users.findBySurname(anyString())).thenAnswer(invocation -> {
            String surname = invocation.getArgument(0);
            return users.getAllPlayers().stream().filter(user -> user.surname() != null
                    && user.surname().equalsIgnoreCase(surname.strip())).toList();
        });
        when(users.findByUsername(eq(IdentityProvider.TELEGRAM), anyString(), any(UUID.class)))
                .thenAnswer(call -> users.findByUsername(call.getArgument(0), call.getArgument(1)));
        when(users.findBySurname(anyString(), any(UUID.class)))
                .thenAnswer(call -> users.findBySurname(call.getArgument(0)));
        when(tournaments.getTds(ownerId)).thenReturn(List.of(owner));
        when(tournaments.getAllPlayers(ownerId)).thenReturn(new TournamentPlayers(List.of(), List.of()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"IMP", "MP"})
    public void creationWizardUsesInlineCountButtonsAndRejectsStaleCallbacks(String countType) throws Exception {
        UserSession session = new TournamentCreationHandler(tournaments).handle(message("/create"), client, ownerId).orElseThrow();
        String movement = buttonEnding(":movement:true");
        assertFalse(session.handleMessage(callback("outdated:movement:true"), client));
        assertFalse(session.handleMessage(callback(movement), client));
        assertFalse(session.handleMessage(callback(movement), client));
        String selection = buttonEnding(":count:" + countType);
        assertFalse(session.handleMessage(callback("outdated:count:" + countType), client));
        assertTrue(lastMessage().getReplyMarkup() instanceof InlineKeyboardMarkup);
        assertFalse(session.handleMessage(callback(selection), client));
        assertFalse(session.handleMessage(callback(selection), client));
        assertFalse(session.handleMessage(message("8"), client));
        assertFalse(session.handleMessage(message("Клубный турнир"), client));
        verify(tournaments, never()).createTournament(any(), anyInt(), anyString(), anyString(), any(), anyBoolean());
        assertTrue(session.handleMessage(message("4"), client));
        verify(tournaments).createTournament(ownerId, 8, countType, "Клубный турнир", 4, true);
    }

    @ParameterizedTest
    @ValueSource(strings = {"IMP", "MP"})
    public void creationWithoutMovementSkipsBoardAndRoundQuestions(String countType) throws Exception {
        UserSession session = new TournamentCreationHandler(tournaments).handle(message("/create"), client, ownerId).orElseThrow();
        assertTrue(buttons().stream().map(InlineKeyboardButton::getText).toList().containsAll(List.of("С движением", "Без движения")));
        assertFalse(session.handleMessage(callback(buttonEnding(":movement:false")), client));
        assertFalse(session.handleMessage(callback(buttonEnding(":count:" + countType)), client));
        assertTrue(lastMessage().getText().contains("название"));
        assertTrue(session.handleMessage(message("Свободная игра"), client));
        verify(tournaments).createTournament(ownerId, null, countType, "Свободная игра", null, false);
        assertTrue(sentMessages().stream().noneMatch(sent -> sent.getText().contains("Введите количество")));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void currentShowsBothRolesAndListsEachTournamentOnce(boolean sameTournament) throws Exception {
        var played = new CurrentTournamentsDto.TournamentDetails(new TournamentDto(UUID.randomUUID(), ownerId,
                List.of(ownerId), "MP", null, null, "Как игрок", TournamentStatus.STARTED, false),
                new TournamentPlayers(List.of(alice), List.of()));
        CurrentTournamentsDto.TournamentDetails directed = sameTournament ? played : new CurrentTournamentsDto.TournamentDetails(new TournamentDto(UUID.randomUUID(), ownerId,
                List.of(ownerId), "MP", null, null, "Как судья", TournamentStatus.CREATED, false),
                new TournamentPlayers(List.of(bob), List.of()));
        when(tournaments.getCurrentTournaments(ownerId)).thenReturn(new CurrentTournamentsDto(played, directed));
        assertTrue(new GetCurrentTournamentsHandler(tournaments).handle(message("/current"), client, ownerId).isEmpty());
        String text = lastMessage().getText();
        assertTrue(text.contains("Анна Иванова"));
        assertEquals(sameTournament ? 1 : 2, text.split("Участники турнира:", -1).length - 1);
        assertTrue(sameTournament ? text.contains("Вы игрок и судья") : text.contains("Борис Петров") && text.contains("Вы судья"));
        verify(tournaments).getCurrentTournaments(ownerId);
        assertFalse(TelegramCommandMenu.commandNames(new thor.bridge_tournament.core.port.dto.UserTournamentContextDto(ownerId, null, null)).contains(TelegramCommand.CURRENT));
    }

    @Test
    public void movementCreationRejectsNonPositiveCountsAndAllowsRetry() throws Exception {
        UserSession session = new TournamentCreationHandler(tournaments).handle(message("/create"), client, ownerId).orElseThrow();
        assertFalse(session.handleMessage(callback(buttonEnding(":movement:true")), client));
        assertFalse(session.handleMessage(message("IMP"), client));
        for (String invalid : List.of("0", "-1", "abc")) {
            assertFalse(session.handleMessage(message(invalid), client));
        }
        assertFalse(session.handleMessage(message("8"), client));
        assertFalse(session.handleMessage(message("Club"), client));
        for (String invalid : List.of("0", "-1", "abc")) {
            assertFalse(session.handleMessage(message(invalid), client));
        }
        verify(tournaments, never()).createTournament(any(), any(), anyString(), anyString(), any(), anyBoolean());
        assertTrue(session.handleMessage(message("4"), client));
        verify(tournaments).createTournament(ownerId, 8, "IMP", "Club", 4, true);
    }

    @Test
    public void pairIncludesInitiatorAndResolvesExternalPartnerByUsername() throws Exception {
        var partner = new UserDto(bob.id(), "partner", bob.name(), bob.surname(), bob.sportCategory());
        when(users.getAllPlayers()).thenReturn(List.of(owner, alice, partner));
        when(tournaments.getAllPlayers(ownerId)).thenReturn(new TournamentPlayers(List.of(), List.of()));
        UserSession session = new AddTournamentPairHandler(tournaments, users)
                .handle(message("/join"), client, alice.id()).orElseThrow();
        verify(tournaments).getRecentTournaments();
        verifyNoMoreInteractions(tournaments);
        assertFalse(session.handleMessage(callback("old:user:" + bob.id()), client));
        assertFalse(session.handleMessage(message("@owner"), client));
        assertTrue(lastMessage().getText().contains("Первым игроком пары будете вы"));
        assertFalse(session.handleMessage(message("@same_username"), client));
        assertTrue(lastMessage().getText().contains("Укажите партнёра"));
        assertTrue(sentMessages().stream().anyMatch(message -> message.getText().contains("самим собой")));
        verify(tournaments, never()).addPair(any(), any(), any());
        assertTrue(session.handleMessage(message("@PARTNER"), client));
        assertTrue(session.handleMessage(message("@PARTNER"), client));
        verify(tournaments, times(1)).addPair(ownerId, alice.id(), bob.id());
        verify(tournaments, never()).getAllPlayers(alice.id());
    }

    @Test
    public void userSelectionSupportsPaginationAndIgnoresInvalidInput() throws Exception {
        List<UserDto> candidates = IntStream.range(0, 20)
                .mapToObj(i -> new UserDto(UUID.randomUUID(), null, "Игрок %02d".formatted(i), "Иванов", null)).toList();
        when(users.getAllPlayers()).thenReturn(candidates);
        UserSession session = new AddTournamentDirectorHandler(tournaments, users)
                .handle(message("/addtd"), client, ownerId).orElseThrow();
        assertFalse(session.handleMessage(message("не кнопка"), client));
        assertFalse(session.handleMessage(message("Иванов"), client));
        String next = buttonEnding(":page:1");
        assertFalse(session.handleMessage(callback(next.replace("page:1", "page:9999")), client));
        assertFalse(session.handleMessage(callback(next), client));
        assertTrue(lastMessage().getText().contains("Страница 2 из 3"));
        assertTrue(buttons().stream().allMatch(button -> button.getCallbackData().getBytes(StandardCharsets.UTF_8).length <= 64));
        assertTrue(session.handleMessage(callback(userButton(candidates.get(12))), client));
        verify(tournaments).addTournamentDirector(ownerId, candidates.get(12).id());
    }

    @Test
    public void retryingTelegramReplyDoesNotRepeatSuccessfulMutation() throws Exception {
        UserSession session = new AddTournamentPlayerHandler(tournaments, users)
                .handle(message("/joinwithoutpartner"), client, alice.id()).orElseThrow();
        Update selection = message("@owner");
        when(client.execute(any(SendMessage.class))).thenThrow(new TelegramApiException("Reply failed")).thenReturn(new Message());
        assertFalse(session.handleMessage(selection, client));
        assertTrue(session.handleMessage(selection, client));
        verify(tournaments, times(1)).addPlayer(ownerId, alice.id());
    }

    @Test
    public void leaveUsesCommandAuthorAndReportsBothDepartingPlayers() throws Exception {
        when(tournaments.leaveTournament(alice.id())).thenReturn(List.of(alice, bob));
        var handler = new LeaveTournamentHandler(tournaments);
        assertTrue(handler.canHandle("LEAVE"));
        assertTrue(handler.handle(message("/leave"), client, alice.id()).isEmpty());
        verify(tournaments).leaveTournament(alice.id());
        assertTrue(lastMessage().getText().contains("Ваша пара покинула турнир"));
        assertTrue(lastMessage().getText().contains(alice.surname()));
        assertTrue(lastMessage().getText().contains(bob.surname()));
    }

    @Test
    public void unknownOrAmbiguousDirectorUsernameDoesNotRegisterAnyone() throws Exception {
        UserSession session = new AddTournamentPlayerHandler(tournaments, users)
                .handle(message("/joinwithoutpartner"), client, alice.id()).orElseThrow();
        assertFalse(session.handleMessage(message("@missing"), client));
        assertFalse(session.handleMessage(message("@"), client));
        assertFalse(session.handleMessage(message("@same_username"), client));
        assertTrue(sentMessages().stream().anyMatch(message -> message.getText().contains("не найден")));
        assertTrue(lastMessage().getText().contains("Выберите пользователя из результатов поиска"));
        verify(tournaments).getRecentTournaments();
        verifyNoMoreInteractions(tournaments);
        assertTrue(session.handleMessage(message("@owner"), client));
        verify(tournaments).addPlayer(ownerId, alice.id());
    }

    @Test
    public void usernameLookupUsesTelegramProviderAndIgnoresUnlinkedLegacyProfile() throws Exception {
        var legacy = new UserDto(UUID.randomUUID(), "owner", "Старый профиль", null, 1.0);
        when(users.getAllPlayers()).thenReturn(List.of(owner, legacy, alice));
        doReturn(List.of(owner)).when(users).findByUsername(IdentityProvider.TELEGRAM, "owner");
        UserSession session = new AddTournamentPlayerHandler(tournaments, users)
                .handle(message("/joinwithoutpartner"), client, alice.id()).orElseThrow();
        assertTrue(session.handleMessage(message("@owner"), client));
        verify(users).findByUsername(IdentityProvider.TELEGRAM, "owner");
        verify(tournaments).addPlayer(ownerId, alice.id());
        verify(tournaments, never()).getAllPlayers(legacy.id());
    }

    @Test
    public void pairRechecksInitiatorParticipationAfterDirectorStep() throws Exception {
        var partner = new UserDto(bob.id(), "partner", bob.name(), bob.surname(), bob.sportCategory());
        when(users.getAllPlayers()).thenReturn(List.of(owner, alice, partner));
        when(tournaments.getAllPlayers(ownerId)).thenReturn(new TournamentPlayers(List.of(alice, partner), List.of()));
        UserSession session = new AddTournamentPairHandler(tournaments, users)
                .handle(message("/join"), client, alice.id()).orElseThrow();
        assertFalse(session.handleMessage(message("@owner"), client));
        when(tournaments.getAllPlayers(ownerId)).thenReturn(new TournamentPlayers(List.of(partner),
                List.of(new PairDto(UUID.randomUUID(), alice, owner))));
        assertFalse(session.handleMessage(message("@partner"), client));
        verify(tournaments, never()).addPair(any(), any(), any());
    }

    @Test
    public void directorAddsExternalPlayersByUsernameWithoutPriorTournamentRegistration() throws Exception {
        var first = new UserDto(alice.id(), "outside_first", alice.name(), alice.surname(), alice.sportCategory());
        var second = new UserDto(bob.id(), "outside_second", bob.name(), bob.surname(), bob.sportCategory());
        when(users.getAllPlayers()).thenReturn(List.of(owner, first, second));
        when(tournaments.getAllPlayers(ownerId)).thenReturn(new TournamentPlayers(List.of(), List.of()));
        UserSession session = new AddTournamentPairByDirectorHandler(tournaments, users)
                .handle(message("/addtournamentpair"), client, ownerId).orElseThrow();
        assertTrue(lastMessage().getText().contains("Укажите первого игрока"));
        assertFalse(session.handleMessage(message("@unknown"), client));
        assertFalse(session.handleMessage(message("@OUTSIDE_FIRST"), client));
        assertTrue(lastMessage().getText().contains("Укажите второго игрока"));
        assertFalse(session.handleMessage(message("@outside_first"), client));
        verify(tournaments, never()).addPair(any(), any(), any());
        assertTrue(session.handleMessage(message("@outside_second"), client));
        verify(tournaments).addPair(ownerId, first.id(), second.id());
        verify(users).findByUsername(IdentityProvider.TELEGRAM, "OUTSIDE_FIRST");
    }

    @Test
    public void directorRemovalSelectsPairedPlayerWithoutUsernameAndDisplaysRemovedPair() throws Exception {
        var noUsername = new UserDto(alice.id(), null, alice.name(), alice.surname(), alice.sportCategory());
        when(tournaments.getAllPlayers(ownerId)).thenReturn(new TournamentPlayers(List.of(owner),
                List.of(new PairDto(UUID.randomUUID(), noUsername, bob))));
        when(tournaments.removePlayer(ownerId, noUsername.id())).thenReturn(List.of(noUsername, bob));
        UserSession session = new RemoveTournamentPlayerHandler(tournaments, users)
                .handle(message("/removeplayer"), client, ownerId).orElseThrow();
        assertTrue(session.handleMessage(callback(userButton(noUsername)), client));
        verify(tournaments).removePlayer(ownerId, noUsername.id());
        assertTrue(lastMessage().getText().contains("удалена пара"));
        assertTrue(lastMessage().getText().contains("Анна Иванова — Борис Петров"));
        verifyNoInteractions(users);
    }

    @Test
    public void staleRemovedPlayerAndAnotherUsersClicksCannotDeleteTournamentParticipants() throws Exception {
        when(tournaments.getAllPlayers(ownerId)).thenReturn(new TournamentPlayers(List.of(alice, bob), List.of()));
        UserSession session = new RemoveTournamentPlayerHandler(tournaments, users)
                .handle(message("/removeplayer"), client, ownerId).orElseThrow();
        String first = userButton(alice);
        Update foreign = callback(first);
        foreign.getCallbackQuery().setFrom(new User(5_000_000_002L, "Another user", false));
        assertFalse(session.handleMessage(foreign, client));
        when(tournaments.getAllPlayers(ownerId)).thenReturn(new TournamentPlayers(List.of(bob), List.of()));
        assertFalse(session.handleMessage(callback(first), client));
        verify(tournaments, never()).removePlayer(any(), any());
        assertTrue(buttons().stream().noneMatch(button -> button.getCallbackData().endsWith(alice.id().toString())));
    }

    @Test
    public void startRequiresItsOwnConfirmationAndRunsOnlyOnce() throws Exception {
        UUID tournament = UUID.randomUUID();
        when(tournaments.getStartOptions(ownerId)).thenReturn(new TournamentStartOptionsDto(
                new TournamentPlayers(List.of(alice), List.of(), tournament), false, 0));
        UserSession session = new StartTournamentHandler(tournaments)
                .handle(message("/starttournament"), client, ownerId).orElseThrow();
        assertTrue(lastMessage().getText().contains("Игроков без пары: 1"));
        String confirm = buttonEnding(":start");
        assertFalse(session.handleMessage(callback("old:start"), client));
        verify(tournaments, never()).startTournament(any(), any());
        assertTrue(session.handleMessage(callback(confirm), client));
        assertTrue(session.handleMessage(callback(confirm), client));
        verify(tournaments, times(1)).startTournament(ownerId, tournament);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void startWithMovementUsesTheSelectedFormatAndTheTournamentFromThePrompt(boolean team) throws Exception {
        UUID tournament = UUID.randomUUID();
        when(tournaments.getStartOptions(ownerId)).thenReturn(new TournamentStartOptionsDto(
                new TournamentPlayers(List.of(), List.of(), tournament), true, 4));
        when(tournaments.startTeamTournament(ownerId, tournament)).thenReturn(new TeamTournamentStartDto(List.of(), 0, 0));
        UserSession session = new StartTournamentHandler(tournaments)
                .handle(message("/starttournament"), client, ownerId).orElseThrow();
        assertEquals(List.of("Парный", "Командный"), selectionButtons(client).stream().map(InlineKeyboardButton::getText).toList());
        Update foreign = callback(buttonEnding(team ? ":teams" : ":pairs"));
        foreign.getCallbackQuery().setFrom(new User(42L, "Другой", false));
        assertFalse(session.handleMessage(foreign, client));
        verify(tournaments, never()).startTeamTournament(any(), any());
        verify(tournaments, never()).startTournament(any(), any());
        assertTrue(session.handleMessage(callback(buttonEnding(team ? ":teams" : ":pairs")), client));
        if (team) verify(tournaments).startTeamTournament(ownerId, tournament);
        else verify(tournaments).startTournament(ownerId, tournament);
    }

    @Test
    public void boardDialogValidatesInputAndPassesDatabaseIdToService() throws Exception {
        UserSession session = new AddTournamentBoardHandler(tournaments)
                .handle(message("/addtournamentboard"), client, ownerId).orElseThrow();
        for (String input : List.of("abc", "0", "-2", "999999999999999")) {
            assertFalse(session.handleMessage(message(input), client));
        }
        assertFalse(session.handleMessage(callback("old:button"), client));
        verify(tournaments, never()).addBoardToTournament(anyInt(), any());
        assertTrue(session.handleMessage(message(" 12345 "), client));
        verify(tournaments).addBoardToTournament(12345, ownerId);
    }

    @Test
    public void directorAndPlayerListsContainProfilesAndSeparatePairsFromUnpairedPlayers() throws Exception {
        var noName = new UserDto(UUID.randomUUID(), null, null, null, null);
        when(tournaments.getTds(ownerId)).thenReturn(List.of(alice, noName));
        assertTrue(new GetTournamentDirectorsHandler(tournaments).handle(message("/tds"), client, ownerId).isEmpty());
        assertTrue(lastMessage().getText().contains("Анна Иванова (@same_username)"));
        assertTrue(lastMessage().getText().contains("Пользователь без имени"));
        assertFalse(lastMessage().getText().contains("null"));
        when(tournaments.getAllPlayers(ownerId)).thenReturn(new TournamentPlayers(
                List.of(owner), List.of(new PairDto(UUID.randomUUID(), alice, bob))));
        assertTrue(new GetTournamentPlayersHandler(tournaments).handle(message("/players"), client, ownerId).isEmpty());
        assertTrue(lastMessage().getText().contains("Участники турнира: 3"));
        assertTrue(lastMessage().getText().contains("Пары: 1"));
        assertTrue(lastMessage().getText().contains("Без пары: 1"));
        assertNull(lastMessage().getParseMode());
    }

    @Test
    public void longListsAreSplitAndUserProvidedTextIsNotInterpretedAsMarkup() throws Exception {
        List<UserDto> profiles = IntStream.range(0, 100)
                .mapToObj(i -> new UserDto(UUID.randomUUID(), "player" + i, "<b>Имя</b>" + "😀".repeat(100), "Фамилия".repeat(100), null))
                .toList();
        TournamentMessages.directors(client, 1L, profiles);
        List<SendMessage> messages = sentMessages();
        assertTrue(messages.size() > 1);
        assertTrue(messages.stream().allMatch(message -> message.getText().length() <= 4096 && message.getParseMode() == null));
        assertTrue(messages.getFirst().getText().contains("<b>Имя</b>"));
        for (int i = 0; i < 100; i++) {
            String handle = "(@player" + i + ")";
            assertEquals(1, messages.stream().filter(message -> message.getText().contains(handle)).count());
        }
    }

    @Test
    public void surnameLookupListsAllMatchesAndNewSearchInvalidatesOldButtons() throws Exception {
        var another = new UserDto(UUID.randomUUID(), null, "Вера", alice.surname(), 4d);
        when(users.getAllPlayers()).thenReturn(List.of(owner, alice, another, bob));
        UserSession session = new AddTournamentDirectorHandler(tournaments, users)
                .handle(message("/addtd"), client, ownerId).orElseThrow();
        assertFalse(session.handleMessage(message("  иВаНоВа  "), client));
        assertTrue(buttons().stream().anyMatch(button -> button.getCallbackData().endsWith(alice.id().toString())));
        assertTrue(buttons().stream().anyMatch(button -> button.getCallbackData().endsWith(another.id().toString())));
        String oldSelection = userButton(alice);
        verify(tournaments, never()).addTournamentDirector(any(), any());
        assertFalse(session.handleMessage(message("Петров"), client));
        assertFalse(session.handleMessage(callback(oldSelection), client));
        assertTrue(session.handleMessage(callback(userButton(bob)), client));
        verify(tournaments).addTournamentDirector(ownerId, bob.id());
        verify(users).findBySurname("иВаНоВа");
        verify(users, never()).findByUsername(any(), anyString());
    }

    @Test
    public void pairRegistrationRequiresSurnameSelectionForDirectorAndExternalPartner() throws Exception {
        UserSession session = new AddTournamentPairHandler(tournaments, users)
                .handle(message("/join"), client, alice.id()).orElseThrow();
        assertFalse(session.handleMessage(message("Орлов"), client));
        String directorButton = userButton(owner);
        assertFalse(session.handleMessage(callback(directorButton), client));
        assertFalse(session.handleMessage(message("Петров"), client));
        assertFalse(session.handleMessage(callback(directorButton), client));
        verify(tournaments, never()).addPair(any(), any(), any());
        assertTrue(session.handleMessage(callback(userButton(bob)), client));
        verify(tournaments).addPair(ownerId, alice.id(), bob.id());
    }

    @ParameterizedTest
    @ValueSource(strings = {"join", "joinwithoutpartner"})
    public void recentTournamentButtonsSupportPaginationAndKeepTheSelectedUuidAndCommandAuthor(String command) throws Exception {
        List<TournamentSummaryDto> recent = IntStream.range(0, 13).mapToObj(i -> new TournamentSummaryDto(UUID.randomUUID(), "Клуб " + i)).toList();
        TournamentSummaryDto chosen = recent.get(10);
        var partner = new UserDto(bob.id(), "partner", bob.name(), bob.surname(), bob.sportCategory());
        when(users.getAllPlayers()).thenReturn(List.of(owner, alice, partner));
        when(tournaments.getRecentTournaments()).thenReturn(recent);
        when(tournaments.getRegistrationPlayers(chosen.id())).thenReturn(new TournamentPlayers(List.of(), List.of()));
        CommandHandler handler = command.equals("join") ? new AddTournamentPairHandler(tournaments, users)
                : new AddTournamentPlayerHandler(tournaments, users);
        UserSession session = handler.handle(message("/" + command), client, alice.id()).orElseThrow();
        assertTrue(lastMessage().getText().contains("за последний час"));
        String firstPageChoice = buttonEnding(":tournament:" + recent.getFirst().id());
        assertFalse(session.handleMessage(callback("old:tournament:" + chosen.id()), client));
        assertFalse(session.handleMessage(callback(firstPageChoice.replace(recent.getFirst().id().toString(), chosen.id().toString())), client));
        assertFalse(session.handleMessage(callback(buttonEnding(":page:1")), client));
        assertFalse(session.handleMessage(callback(firstPageChoice), client));
        String choice = buttonEnding(":tournament:" + chosen.id());
        Update foreign = callback(choice);
        foreign.getCallbackQuery().setFrom(new User(999L, "Другой", false));
        assertFalse(session.handleMessage(foreign, client));
        verify(tournaments, never()).getRegistrationPlayers(any());
        boolean pair = command.equals("join");
        assertEquals(!pair, session.handleMessage(callback(choice), client));
        if (pair) {
            assertTrue(lastMessage().getText().contains("Клуб 10"));
            assertFalse(session.handleMessage(callback(choice), client));
            assertTrue(session.handleMessage(message("@partner"), client));
        }
        assertTrue(session.handleMessage(callback(choice), client));
        verify(tournaments, times(1)).joinTournament(chosen.id(), alice.id(), pair ? partner.id() : null);
        verify(tournaments, times(1)).getRecentTournaments();
        verify(tournaments, never()).addPair(any(), any(), any());
        verify(tournaments, never()).addPlayer(any(), any());
    }

    @Test
    public void alreadyAssignedDirectorCanBeReplacedByAnotherLookup() throws Exception {
        UserSession session = new AddTournamentDirectorHandler(tournaments, users)
                .handle(message("/addtd"), client, ownerId).orElseThrow();
        assertFalse(session.handleMessage(message("@owner"), client));
        assertTrue(sentMessages().stream().anyMatch(sent -> sent.getText().contains("уже является судьёй")));
        assertFalse(session.handleMessage(message("Петров"), client));
        assertTrue(session.handleMessage(callback(userButton(bob)), client));
        verify(tournaments, never()).addTournamentDirector(ownerId, ownerId);
        verify(tournaments).addTournamentDirector(ownerId, bob.id());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void joinCanRegisterPartnerUsingExistingFormWithoutChangingTheInitiatorsProfile(boolean chooseTournament) throws Exception {
        UUID tournamentId = UUID.randomUUID();
        UUID partnerId = UUID.randomUUID();
        var tournament = new TournamentSummaryDto(tournamentId, "Партнёр без телефона");
        var participants = new TournamentPlayers(List.of(alice), List.of(), tournamentId);
        when(tournaments.getRecentTournaments()).thenReturn(List.of(tournament));
        when(tournaments.getRegistrationPlayers(tournamentId)).thenReturn(participants);
        when(tournaments.getAllPlayers(ownerId)).thenReturn(participants);
        when(tournaments.registerPartnerAndJoin(eq(tournamentId), eq(alice.id()), any())).thenReturn(partnerId);
        UserSession session = new AddTournamentPairHandler(tournaments, users)
                .handle(message("/join"), client, alice.id()).orElseThrow();
        assertFalse(session.handleMessage(chooseTournament ? callback(buttonEnding(":tournament:" + tournamentId))
                : message("@owner"), client));
        InlineKeyboardButton register = buttons().stream().filter(button -> button.getText().equals("Зарегистрировать")).findFirst().orElseThrow();
        assertFalse(session.handleMessage(callback("register-partner:outdated"), client));
        assertFalse(session.handleMessage(callback(register.getCallbackData()), client));
        assertTrue(lastMessage().getText().contains("имя партнёра"));
        assertFalse(session.handleMessage(callback(register.getCallbackData()), client));
        Update foreign = message("Чужоеимя");
        foreign.getMessage().setFrom(new User(999L, "Другой", false));
        assertFalse(session.handleMessage(foreign, client));
        assertFalse(session.handleMessage(message("Иван"), client));
        assertTrue(lastMessage().getText().contains("фамилию партнёра"));
        assertFalse(session.handleMessage(message("Иванов"), client));
        assertTrue(lastMessage().getText().contains("разряд партнёра"));
        verify(tournaments, never()).registerPartnerAndJoin(any(), any(), any());
        assertTrue(session.handleMessage(message("-"), client));
        assertTrue(lastMessage().getText().contains("Иван Иванов"));
        assertTrue(lastMessage().getText().contains("записаны парой"));
        assertTrue(session.handleMessage(message("-"), client));
        ArgumentCaptor<UserDto> profile = org.mockito.ArgumentCaptor.forClass(UserDto.class);
        verify(tournaments, times(1)).registerPartnerAndJoin(eq(tournamentId), eq(alice.id()), profile.capture());
        assertEquals(new UserDto(null, null, "Иван", "Иванов", null), profile.getValue());
        verify(users, never()).register(any());
        verify(tournaments, never()).addPair(any(), any(), any());
        verify(tournaments, never()).joinTournament(any(), any(), any());
    }

    private List<SendMessage> sentMessages() {
        return mockingDetails(client).getInvocations().stream().map(invocation -> invocation.getArgument(0))
                .filter(SendMessage.class::isInstance).map(SendMessage.class::cast).toList();
    }

    private SendMessage lastMessage() {
        return sentMessages().getLast();
    }

    private List<InlineKeyboardButton> buttons() {
        return selectionButtons(client);
    }

    private String userButton(UserDto user) {
        return buttonEnding(":user:" + user.id());
    }

    private String buttonEnding(String suffix) {
        return selectionButton(client, suffix);
    }

    public static List<InlineKeyboardButton> selectionButtons(TelegramClient client) {
        SendMessage message = mockingDetails(client).getInvocations().stream().map(invocation -> invocation.getArgument(0))
                .filter(SendMessage.class::isInstance).map(SendMessage.class::cast)
                .filter(sent -> sent.getReplyMarkup() instanceof InlineKeyboardMarkup).toList().getLast();
        return ((InlineKeyboardMarkup) message.getReplyMarkup()).getKeyboard().stream().flatMap(List::stream).toList();
    }

    public static String selectionButton(TelegramClient client, String suffix) {
        return selectionButtons(client).stream().map(InlineKeyboardButton::getCallbackData)
                .filter(data -> data.endsWith(suffix)).findFirst().orElseThrow();
    }

    public static Update message(String text) {
        var message = new Message();
        message.setChat(new Chat(100L, "private"));
        message.setFrom(new User(5_000_000_001L, "Director", false));
        message.setText(text);
        var update = new Update();
        update.setMessage(message);
        return update;
    }

    public static Update callback(String data) {
        var callback = new CallbackQuery();
        callback.setId(UUID.randomUUID().toString());
        callback.setFrom(new User(5_000_000_001L, "Director", false));
        callback.setMessage(message("buttons").getMessage());
        callback.setData(data);
        var update = new Update();
        update.setCallbackQuery(callback);
        return update;
    }
}
