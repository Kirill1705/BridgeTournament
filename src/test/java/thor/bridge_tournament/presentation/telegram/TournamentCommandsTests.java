package thor.bridge_tournament.presentation.telegram;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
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
import thor.bridge_tournament.core.exception.TournamentNotFoundException;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentPlayers;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.input.UserService;
import thor.bridge_tournament.presentation.telegram.handler.*;

import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TournamentCommandsTests {
    private final UUID ownerId = UUID.randomUUID();
    private final UserDto owner = new UserDto(ownerId, "owner", "Судья", "Орлов", 1.0);
    private final UserDto alice = new UserDto(UUID.randomUUID(), "same_username", "Анна", "Иванова", 2.0);
    private final UserDto bob = new UserDto(UUID.randomUUID(), "same_username", "Борис", "Петров", 3.0);
    private final TournamentService tournaments = mock(TournamentService.class);
    private final UserService users = mock(UserService.class);
    private final TelegramClient client = mock(TelegramClient.class);

    @BeforeEach
    void defaults() {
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
        when(tournaments.getTds(ownerId)).thenReturn(List.of(owner));
        when(tournaments.getAllPlayers(ownerId)).thenReturn(new TournamentPlayers(List.of(), List.of()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"IMP", "MP"})
    void creationWizardUsesInlineCountButtonsAndRejectsStaleCallbacks(String countType) throws Exception {
        var session = new TournamentCreationHandler(tournaments).handle(message("/create"), client, ownerId).orElseThrow();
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
    void creationWithoutMovementSkipsBoardAndRoundQuestions(String countType) throws Exception {
        var session = new TournamentCreationHandler(tournaments).handle(message("/create"), client, ownerId).orElseThrow();
        assertTrue(buttons().stream().map(InlineKeyboardButton::getText).toList().containsAll(List.of("С движением", "Без движения")));
        assertFalse(session.handleMessage(callback(buttonEnding(":movement:false")), client));
        assertFalse(session.handleMessage(callback(buttonEnding(":count:" + countType)), client));
        assertTrue(lastMessage().getText().contains("название"));
        assertTrue(session.handleMessage(message("Свободная игра"), client));
        verify(tournaments).createTournament(ownerId, null, countType, "Свободная игра", null, false);
        assertTrue(sentMessages().stream().noneMatch(sent -> sent.getText().contains("Введите количество")));
    }

    @Test
    void movementCreationRejectsNonPositiveCountsAndAllowsRetry() throws Exception {
        var session = new TournamentCreationHandler(tournaments).handle(message("/create"), client, ownerId).orElseThrow();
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
    void addsExternalDirectorBySurnameAndSelectedUuidWithoutTournamentMembership() throws Exception {
        var session = new AddTournamentDirectorHandler(tournaments, users)
                .handle(message("/addtd"), client, ownerId).orElseThrow();
        assertFalse(session.handleMessage(message("Петров"), client));
        verify(tournaments, never()).addTournamentDirector(any(), any());
        assertTrue(session.handleMessage(callback(userButton(bob)), client));
        verify(tournaments).addTournamentDirector(ownerId, bob.id());
        verify(tournaments, never()).addTournamentDirector(ownerId, alice.id());
        verify(client).execute(any(AnswerCallbackQuery.class));
        assertTrue(lastMessage().getText().contains("Борис Петров (@same_username)"));
    }

    @Test
    void playerWithoutUsernameRegistersThemselfInTheNamedDirectorsTournament() throws Exception {
        var newcomer = new UserDto(UUID.randomUUID(), null, "Вера", "Соколова", 4.0);
        when(users.getAllPlayers()).thenReturn(List.of(owner, alice, bob, newcomer));
        when(tournaments.getAllPlayers(ownerId)).thenReturn(new TournamentPlayers(
                List.of(owner), List.of(new PairDto(UUID.randomUUID(), alice, bob))));
        var session = new AddTournamentPlayerHandler(tournaments, users)
                .handle(message("/joinwithoutpartner"), client, newcomer.id()).orElseThrow();
        verifyNoInteractions(tournaments);
        assertTrue(lastMessage().getText().contains("создателя или судью"));
        assertTrue(session.handleMessage(message("  @OwNeR  "), client));
        verify(tournaments).addPlayer(ownerId, newcomer.id());
        verify(tournaments, never()).getAllPlayers(newcomer.id());
    }

    @Test
    void pairIncludesInitiatorAndResolvesExternalPartnerByUsername() throws Exception {
        var partner = new UserDto(bob.id(), "partner", bob.name(), bob.surname(), bob.sportCategory());
        when(users.getAllPlayers()).thenReturn(List.of(owner, alice, partner));
        when(tournaments.getAllPlayers(ownerId)).thenReturn(new TournamentPlayers(List.of(), List.of()));
        var session = new AddTournamentPairHandler(tournaments, users)
                .handle(message("/join"), client, alice.id()).orElseThrow();
        verifyNoInteractions(tournaments);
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
    void userSelectionSupportsPaginationAndIgnoresInvalidInput() throws Exception {
        var candidates = IntStream.range(0, 20)
                .mapToObj(i -> new UserDto(UUID.randomUUID(), null, "Игрок %02d".formatted(i), "Иванов", null)).toList();
        when(users.getAllPlayers()).thenReturn(candidates);
        var session = new AddTournamentDirectorHandler(tournaments, users)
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
    void surnameSelectionCanBeCancelledAndMissingUsersAllowRetry() throws Exception {
        var session = new AddTournamentDirectorHandler(tournaments, users)
                .handle(message("/addtd"), client, ownerId).orElseThrow();
        assertFalse(session.handleMessage(message("Иванова"), client));
        assertTrue(session.handleMessage(callback(buttonEnding(":cancel")), client));
        verify(tournaments, never()).addTournamentDirector(any(), any());
        when(users.getAllPlayers()).thenReturn(List.of(owner));
        var retry = new AddTournamentDirectorHandler(tournaments, users)
                .handle(message("/addtd"), client, ownerId).orElseThrow();
        assertFalse(retry.handleMessage(message("Несуществующий"), client));
        assertTrue(sentMessages().stream().anyMatch(sent -> sent.getText().contains("не найдены")));
        verify(tournaments, never()).addTournamentDirector(any(), any());
    }

    @Test
    void retryingTelegramReplyDoesNotRepeatSuccessfulMutation() throws Exception {
        var session = new AddTournamentPlayerHandler(tournaments, users)
                .handle(message("/joinwithoutpartner"), client, alice.id()).orElseThrow();
        var selection = message("@owner");
        when(client.execute(any(SendMessage.class))).thenThrow(new TelegramApiException("Reply failed")).thenReturn(new Message());
        assertFalse(session.handleMessage(selection, client));
        assertTrue(session.handleMessage(selection, client));
        verify(tournaments, times(1)).addPlayer(ownerId, alice.id());
    }

    @Test
    void unknownOrAmbiguousDirectorUsernameDoesNotRegisterAnyone() throws Exception {
        var session = new AddTournamentPlayerHandler(tournaments, users)
                .handle(message("/joinwithoutpartner"), client, alice.id()).orElseThrow();
        assertFalse(session.handleMessage(message("@missing"), client));
        assertFalse(session.handleMessage(message("@"), client));
        assertFalse(session.handleMessage(message("@same_username"), client));
        assertTrue(sentMessages().stream().anyMatch(message -> message.getText().contains("не найден")));
        assertTrue(lastMessage().getText().contains("Выберите пользователя из результатов поиска"));
        verifyNoInteractions(tournaments);
        assertTrue(session.handleMessage(message("@owner"), client));
        verify(tournaments).addPlayer(ownerId, alice.id());
    }

    @Test
    void directorWithoutCurrentTournamentCanBeCorrected() throws Exception {
        var withoutTournament = new UserDto(UUID.randomUUID(), "no_tournament", null, null, 1.0);
        when(users.getAllPlayers()).thenReturn(List.of(owner, alice, withoutTournament));
        when(tournaments.getAllPlayers(withoutTournament.id())).thenThrow(new TournamentNotFoundException(withoutTournament.id()));
        var session = new AddTournamentPlayerHandler(tournaments, users)
                .handle(message("/joinwithoutpartner"), client, alice.id()).orElseThrow();
        assertFalse(session.handleMessage(message("@no_tournament"), client));
        assertTrue(sentMessages().stream().anyMatch(message -> message.getText().contains("нет текущего турнира в роли судьи")));
        verify(tournaments, never()).addPlayer(any(), any());
        assertTrue(session.handleMessage(message("@owner"), client));
        verify(tournaments).addPlayer(ownerId, alice.id());
    }

    @Test
    void usernameLookupUsesTelegramProviderAndIgnoresUnlinkedLegacyProfile() throws Exception {
        var legacy = new UserDto(UUID.randomUUID(), "owner", "Старый профиль", null, 1.0);
        when(users.getAllPlayers()).thenReturn(List.of(owner, legacy, alice));
        doReturn(List.of(owner)).when(users).findByUsername(IdentityProvider.TELEGRAM, "owner");
        var session = new AddTournamentPlayerHandler(tournaments, users)
                .handle(message("/joinwithoutpartner"), client, alice.id()).orElseThrow();
        assertTrue(session.handleMessage(message("@owner"), client));
        verify(users).findByUsername(IdentityProvider.TELEGRAM, "owner");
        verify(tournaments).addPlayer(ownerId, alice.id());
        verify(tournaments, never()).getAllPlayers(legacy.id());
    }

    @Test
    void alreadyRegisteredInitiatorCannotBeAddedAgain() throws Exception {
        when(tournaments.getAllPlayers(ownerId)).thenReturn(new TournamentPlayers(List.of(alice), List.of()));
        var session = new AddTournamentPlayerHandler(tournaments, users)
                .handle(message("/joinwithoutpartner"), client, alice.id()).orElseThrow();
        assertFalse(session.handleMessage(message("@owner"), client));
        assertTrue(sentMessages().stream().anyMatch(message -> message.getText().contains("уже записаны")));
        when(tournaments.getAllPlayers(ownerId)).thenReturn(new TournamentPlayers(List.of(), List.of(new PairDto(UUID.randomUUID(), alice, bob))));
        assertFalse(session.handleMessage(message("@owner"), client));
        var pairSession = new AddTournamentPairHandler(tournaments, users)
                .handle(message("/join"), client, alice.id()).orElseThrow();
        assertFalse(pairSession.handleMessage(message("@owner"), client));
        verify(tournaments, never()).addPlayer(any(), any());
        verify(tournaments, never()).addPair(any(), any(), any());
    }

    @Test
    void unknownAmbiguousOrAlreadyPairedPartnerCanBeCorrected() throws Exception {
        var partner = new UserDto(UUID.randomUUID(), "partner", "Партнёр", null, 2.0);
        var occupied = new UserDto(UUID.randomUUID(), "occupied", "Другой игрок", null, 2.0);
        when(users.getAllPlayers()).thenReturn(List.of(owner, alice, bob, partner, occupied));
        when(tournaments.getAllPlayers(ownerId)).thenReturn(new TournamentPlayers(List.of(alice),
                List.of(new PairDto(UUID.randomUUID(), occupied, bob))));
        var session = new AddTournamentPairHandler(tournaments, users)
                .handle(message("/join"), client, alice.id()).orElseThrow();
        assertFalse(session.handleMessage(message("@owner"), client));
        for (String username : List.of("@unknown", "@same_username", "@occupied")) {
            assertFalse(session.handleMessage(message(username), client));
        }
        verify(tournaments, never()).addPair(any(), any(), any());
        assertTrue(session.handleMessage(message("@partner"), client));
        verify(tournaments).addPair(ownerId, alice.id(), partner.id());
    }

    @Test
    void pairRechecksInitiatorParticipationAfterDirectorStep() throws Exception {
        var partner = new UserDto(bob.id(), "partner", bob.name(), bob.surname(), bob.sportCategory());
        when(users.getAllPlayers()).thenReturn(List.of(owner, alice, partner));
        when(tournaments.getAllPlayers(ownerId)).thenReturn(new TournamentPlayers(List.of(alice, partner), List.of()));
        var session = new AddTournamentPairHandler(tournaments, users)
                .handle(message("/join"), client, alice.id()).orElseThrow();
        assertFalse(session.handleMessage(message("@owner"), client));
        when(tournaments.getAllPlayers(ownerId)).thenReturn(new TournamentPlayers(List.of(partner),
                List.of(new PairDto(UUID.randomUUID(), alice, owner))));
        assertFalse(session.handleMessage(message("@partner"), client));
        verify(tournaments, never()).addPair(any(), any(), any());
    }

    @Test
    void directorAddsExternalPlayersByUsernameWithoutPriorTournamentRegistration() throws Exception {
        var first = new UserDto(alice.id(), "outside_first", alice.name(), alice.surname(), alice.sportCategory());
        var second = new UserDto(bob.id(), "outside_second", bob.name(), bob.surname(), bob.sportCategory());
        when(users.getAllPlayers()).thenReturn(List.of(owner, first, second));
        when(tournaments.getAllPlayers(ownerId)).thenReturn(new TournamentPlayers(List.of(), List.of()));
        var session = new AddTournamentPairByDirectorHandler(tournaments, users)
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
    void directorRemovalSelectsPairedPlayerWithoutUsernameAndDisplaysRemovedPair() throws Exception {
        var noUsername = new UserDto(alice.id(), null, alice.name(), alice.surname(), alice.sportCategory());
        when(tournaments.getAllPlayers(ownerId)).thenReturn(new TournamentPlayers(List.of(owner),
                List.of(new PairDto(UUID.randomUUID(), noUsername, bob))));
        when(tournaments.removePlayer(ownerId, noUsername.id())).thenReturn(List.of(noUsername, bob));
        var session = new RemoveTournamentPlayerHandler(tournaments, users)
                .handle(message("/removeplayer"), client, ownerId).orElseThrow();
        assertTrue(session.handleMessage(callback(userButton(noUsername)), client));
        verify(tournaments).removePlayer(ownerId, noUsername.id());
        assertTrue(lastMessage().getText().contains("удалена пара"));
        assertTrue(lastMessage().getText().contains("Анна Иванова — Борис Петров"));
        verifyNoInteractions(users);
    }

    @Test
    void staleRemovedPlayerAndAnotherUsersClicksCannotDeleteTournamentParticipants() throws Exception {
        when(tournaments.getAllPlayers(ownerId)).thenReturn(new TournamentPlayers(List.of(alice, bob), List.of()));
        var session = new RemoveTournamentPlayerHandler(tournaments, users)
                .handle(message("/removeplayer"), client, ownerId).orElseThrow();
        String first = userButton(alice);
        var foreign = callback(first);
        foreign.getCallbackQuery().setFrom(new User(5_000_000_002L, "Another user", false));
        assertFalse(session.handleMessage(foreign, client));
        when(tournaments.getAllPlayers(ownerId)).thenReturn(new TournamentPlayers(List.of(bob), List.of()));
        assertFalse(session.handleMessage(callback(first), client));
        verify(tournaments, never()).removePlayer(any(), any());
        assertTrue(buttons().stream().noneMatch(button -> button.getCallbackData().endsWith(alice.id().toString())));
    }

    @Test
    void cancellingDirectorPairAfterFirstUsernameDoesNotAddAnyone() throws Exception {
        var identities = mock(thor.bridge_tournament.core.port.input.UserIdentityService.class);
        when(identities.resolve(any(), isNull())).thenReturn(Optional.of(ownerId));
        var dispatcher = new MainCommandHandler(List.of(new AddTournamentPairByDirectorHandler(tournaments, users),
                new CancelCommandHandler()), identities);
        try (var clients = mockConstruction(org.telegram.telegrambots.client.okhttp.OkHttpTelegramClient.class)) {
            var bot = new TelegramBotMainClass("test-token", dispatcher, new thor.bridge_tournament.presentation.telegram.exception.ExceptionHandler(), mock(TelegramCommandMenu.class));
            bot.consume(message("/addtournamentpair"));
            bot.consume(message("@owner"));
            bot.consume(message("/cancel"));
            bot.consume(message("@same_username"));
            verify(tournaments, never()).addPair(any(), any(), any());
        }
    }

    @Test
    void startRequiresItsOwnConfirmationAndRunsOnlyOnce() throws Exception {
        when(tournaments.getAllPlayers(ownerId)).thenReturn(new TournamentPlayers(List.of(alice), List.of()));
        var session = new StartTournamentHandler(tournaments)
                .handle(message("/starttournament"), client, ownerId).orElseThrow();
        assertTrue(lastMessage().getText().contains("При игре с движением"));
        assertTrue(lastMessage().getText().contains("не попадёт в расписание"));
        String confirm = buttonEnding(":start");
        assertFalse(session.handleMessage(callback("old:start"), client));
        verify(tournaments, never()).startTournament(any());
        assertTrue(session.handleMessage(callback(confirm), client));
        assertTrue(session.handleMessage(callback(confirm), client));
        verify(tournaments, times(1)).startTournament(ownerId);
    }

    @Test
    void cancellingStartDoesNotStartTournament() throws Exception {
        var session = new StartTournamentHandler(tournaments)
                .handle(message("/starttournament"), client, ownerId).orElseThrow();
        assertTrue(session.handleMessage(callback(buttonEnding(":cancel")), client));
        verify(tournaments, never()).startTournament(any());
    }

    @Test
    void boardDialogValidatesInputAndPassesDatabaseIdToService() throws Exception {
        var session = new AddTournamentBoardHandler(tournaments)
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
    void directorAndPlayerListsContainProfilesAndSeparatePairsFromUnpairedPlayers() throws Exception {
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
    void longListsAreSplitAndUserProvidedTextIsNotInterpretedAsMarkup() throws Exception {
        var profiles = IntStream.range(0, 100)
                .mapToObj(i -> new UserDto(UUID.randomUUID(), "player" + i, "<b>Имя</b>" + "😀".repeat(100), "Фамилия".repeat(100), null))
                .toList();
        TournamentMessages.directors(client, 1L, profiles);
        var messages = sentMessages();
        assertTrue(messages.size() > 1);
        assertTrue(messages.stream().allMatch(message -> message.getText().length() <= 4096 && message.getParseMode() == null));
        assertTrue(messages.getFirst().getText().contains("<b>Имя</b>"));
        for (int i = 0; i < 100; i++) {
            String handle = "(@player" + i + ")";
            assertEquals(1, messages.stream().filter(message -> message.getText().contains(handle)).count());
        }
    }

    @Test
    void missingCurrentTournamentIsReportedBeforeStartingUserSelection() {
        when(tournaments.getTds(ownerId)).thenThrow(new TournamentNotFoundException(ownerId));
        assertDoesNotThrow(() -> assertTrue(new AddTournamentDirectorHandler(tournaments, users)
                .handle(message("/addtd"), client, ownerId).isEmpty()));
        verifyNoInteractions(users);
        assertTrue(lastMessage().getText().contains("доступна создателю или судье"));
    }

    @Test
    void surnameLookupListsAllMatchesAndNewSearchInvalidatesOldButtons() throws Exception {
        var another = new UserDto(UUID.randomUUID(), null, "Вера", alice.surname(), 4d);
        when(users.getAllPlayers()).thenReturn(List.of(owner, alice, another, bob));
        var session = new AddTournamentDirectorHandler(tournaments, users)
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
    void pairRegistrationRequiresSurnameSelectionForDirectorAndExternalPartner() throws Exception {
        var session = new AddTournamentPairHandler(tournaments, users)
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

    @Test
    void alreadyAssignedDirectorCanBeReplacedByAnotherLookup() throws Exception {
        var session = new AddTournamentDirectorHandler(tournaments, users)
                .handle(message("/addtd"), client, ownerId).orElseThrow();
        assertFalse(session.handleMessage(message("@owner"), client));
        assertTrue(sentMessages().stream().anyMatch(sent -> sent.getText().contains("уже является судьёй")));
        assertFalse(session.handleMessage(message("Петров"), client));
        assertTrue(session.handleMessage(callback(userButton(bob)), client));
        verify(tournaments, never()).addTournamentDirector(ownerId, ownerId);
        verify(tournaments).addTournamentDirector(ownerId, bob.id());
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

    static List<InlineKeyboardButton> selectionButtons(TelegramClient client) {
        var message = mockingDetails(client).getInvocations().stream().map(invocation -> invocation.getArgument(0))
                .filter(SendMessage.class::isInstance).map(SendMessage.class::cast)
                .filter(sent -> sent.getReplyMarkup() instanceof InlineKeyboardMarkup).toList().getLast();
        return ((InlineKeyboardMarkup) message.getReplyMarkup()).getKeyboard().stream().flatMap(List::stream).toList();
    }

    static String selectionButton(TelegramClient client, String suffix) {
        return selectionButtons(client).stream().map(InlineKeyboardButton::getCallbackData)
                .filter(data -> data.endsWith(suffix)).findFirst().orElseThrow();
    }

    static Update message(String text) {
        var message = new Message();
        message.setChat(new Chat(100L, "private"));
        message.setFrom(new User(5_000_000_001L, "Director", false));
        message.setText(text);
        var update = new Update();
        update.setMessage(message);
        return update;
    }

    static Update callback(String data) {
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
