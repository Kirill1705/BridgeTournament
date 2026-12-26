package thor.bridge_tournament.presentation.telegram;

import org.springframework.beans.factory.support.StaticListableBeanFactory;
import thor.bridge_tournament.core.domain.settings.BooleanUserSetting;
import thor.bridge_tournament.core.domain.settings.SettingKey;
import thor.bridge_tournament.core.domain.settings.TournamentSettings;
import thor.bridge_tournament.core.port.dto.UserSettingDto;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.core.port.input.UserSettingsService;
import thor.bridge_tournament.infrastructure.ServiceConfig;
import thor.bridge_tournament.presentation.telegram.handler.TournamentCommandMenus;

import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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
import thor.bridge_tournament.core.domain.movement.ScheduledBoard.Placement;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.UserTournamentContextDto;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentPlayers;
import thor.bridge_tournament.core.port.dto.tournament.TournamentTeamDto;
import thor.bridge_tournament.core.port.dto.tournament.CurrentTournamentsDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentContextDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentSummaryDto;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.input.TournamentService.PlayerRemoval;
import thor.bridge_tournament.core.port.input.TournamentSettingsService;
import thor.bridge_tournament.core.port.input.UserService;
import thor.bridge_tournament.presentation.telegram.handler.*;
import thor.bridge_tournament.presentation.telegram.handler.CommandHandler;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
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

    @Test
    public void replacementMenuIdentifiesTheActionAndFindsTemporaryPlayersWithoutTelegram() throws Exception {
        UUID tournamentId = UUID.randomUUID();
        UserDto outgoing = new UserDto(UUID.randomUUID(), null, "Иван", "Тестовый", null, false, tournamentId);
        UserDto replacement = new UserDto(UUID.randomUUID(), null, "Пётр", "Гость", null, false, tournamentId);
        TournamentPlayers participants = new TournamentPlayers(List.of(), List.of(new PairDto(UUID.randomUUID(), outgoing, alice)),
                tournamentId);
        TournamentDto tournament = new TournamentDto(tournamentId, ownerId, List.of(ownerId), "MP", null, null,
                "Замена", TournamentStatus.STARTED, false);
        when(tournaments.getAllPlayers(ownerId)).thenReturn(participants);
        when(tournaments.getCurrentTournaments(ownerId)).thenReturn(new CurrentTournamentsDto(null,
                new CurrentTournamentsDto.TournamentDetails(tournament, participants)));
        doReturn(List.of(replacement)).when(users).findBySurname(replacement.surname(), tournamentId);
        UserIdentityService identities = mock(UserIdentityService.class);
        UserTournamentContextDto context = new UserTournamentContextDto(ownerId, null,
                new TournamentContextDto(tournamentId, TournamentStatus.STARTED, false));
        when(identities.resolve(any(), isNull())).thenReturn(Optional.of(ownerId));
        when(identities.getTournamentContexts(any())).thenAnswer(call -> Map.of(call.<List<?>>getArgument(0).getFirst(), context));
        MainCommandHandler dispatcher = dispatcherForMenu(identities, TournamentCommandMenus::tournamentMenu,
                new ChangeTournamentPlayerHandler(tournaments, users));

        openDirectorSection(dispatcher, client, TournamentMenu.PLAYERS);
        Update tap = menuAction(client, TelegramCommand.CHANGE_PLAYER.getName());
        TournamentCommandMenus.MenuAction action = dispatcher.findMenuAction(tap).orElseThrow();
        assertEquals(TelegramCommand.TOURNAMENT, action.command());
        assertEquals(TelegramCommand.CHANGE_PLAYER.getName(), action.actionName());
        assertEquals(Optional.of(TelegramCommand.CHANGE_PLAYER), TournamentCommandMenus.callbackCommand(tap));
        UserSession session = dispatcher.handleMenuAction(tap, client, action).orElseThrow();

        assertFalse(session.handleMessage(callback(userButton(outgoing)), client));
        assertFalse(session.handleMessage(message(replacement.surname()), client));
        assertTrue(session.handleMessage(callback(userButton(replacement)), client));
        verify(tournaments).changePlayer(ownerId, outgoing.id(), replacement.id());
    }

    private final UUID ownerId = UUID.randomUUID();
    private final UUID selectedTournament = UUID.randomUUID();
    private final UserDto owner = new UserDto(ownerId, "owner", "Судья", "Орлов", 1.0);
    private final UserDto alice = new UserDto(UUID.randomUUID(), "same_username", "Анна", "Иванова", 2.0);
    private final UserDto bob = new UserDto(UUID.randomUUID(), "same_username", "Борис", "Петров", 3.0);
    private final TournamentService tournaments = mock(TournamentService.class);
    private final TournamentSettingsService tournamentSettings = mock(TournamentSettingsService.class);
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
        String selection = buttonEnding(":count:" + countType);
        assertFalse(session.handleMessage(callback("outdated:count:" + countType), client));
        assertTrue(lastMessage().getReplyMarkup() instanceof InlineKeyboardMarkup);
        assertFalse(session.handleMessage(callback(selection), client));
        assertFalse(session.handleMessage(callback(selection), client));
        assertTrue(lastMessage().getText().contains("название"));
        verify(tournaments, never()).createTournament(any(), anyString(), anyString());
        assertTrue(session.handleMessage(message("Клубный турнир"), client));
        verify(tournaments).createTournament(ownerId, countType, "Клубный турнир");
        assertTrue(sentMessages().stream().noneMatch(sent -> sent.getText().contains("Введите количество")));
    }

    @ParameterizedTest
    @CsvSource({"true,false", "false,true", "true,true"})
    public void currentShowsOneRosterImmediatelyForEitherOrBothRoles(boolean player, boolean director) throws Exception {
        UUID playerTournament = UUID.randomUUID();
        UUID directorTournament = UUID.randomUUID();
        PairDto first = new PairDto(UUID.randomUUID(), alice, bob);
        PairDto second = new PairDto(UUID.randomUUID(), owner, new UserDto(UUID.randomUUID(), null, "Олег", "Сидоров", 5d));
        TournamentTeamDto team = new TournamentTeamDto(UUID.randomUUID(), "Север", first, second);
        CurrentTournamentsDto.TournamentDetails played = new CurrentTournamentsDto.TournamentDetails(new TournamentDto(playerTournament, ownerId,
                List.of(ownerId), "MP", null, null, "Клуб", TournamentStatus.STARTED, false),
                new TournamentPlayers(List.of(), List.of(first, second), playerTournament, List.of(team)));
        when(tournaments.getCurrentTournaments(ownerId)).thenReturn(new CurrentTournamentsDto(player ? played : null, director ? played : null));
        when(tournamentSettings.readSettings(ownerId, played.tournament().id())).thenReturn(List.of(
                new UserSettingDto<>(TournamentSettings.IMP_TRIM, 0.125), new UserSettingDto<>(TournamentSettings.TEAMS_ENABLED, true)));
        UserSession session = new GetCurrentTournamentsHandler(tournaments, tournamentSettings).handle(message("/current"), client, ownerId).orElseThrow();
        assertTrue(lastMessage().getText().startsWith("Турнир: Клуб\n"));
        assertTrue(lastMessage().getText().endsWith("\nПары: 2"));
        assertFalse(lastMessage().getText().contains("Север"));
        assertFalse(lastMessage().getText().contains("Анна Иванова"));
        assertEquals(List.of("Посмотреть пары", "Посмотреть команды", "Посмотреть настройки турнира"),
                buttons().stream().map(InlineKeyboardButton::getText).toList());

        String pairs = buttonEnding(":pairs");
        String teams = buttonEnding(":teams");
        String playerSettings = buttonEnding(":settings");
        assertFalse(session.handleMessage(callback(pairs), client));
        assertTrue(lastMessage().getText().contains("\n1) Анна Иванова"));
        assertTrue(lastMessage().getText().contains("\n2) " + TournamentMessages.user(owner)));
        assertFalse(lastMessage().getText().contains("Север"));
        assertFalse(session.handleMessage(callback(teams), client));
        assertTrue(lastMessage().getText().contains("\n1) Север\n"));
        assertTrue(lastMessage().getText().contains("Олег Сидоров"));
        assertFalse(session.handleMessage(callback(playerSettings), client));
        assertTrue(lastMessage().getText().contains("12,5%"));
        assertTrue(lastMessage().getText().contains("Поддержка команд: Да"));
        assertNull(lastMessage().getReplyMarkup());

        var switched = new CurrentTournamentsDto.TournamentDetails(new TournamentDto(directorTournament, ownerId,
                List.of(ownerId), "MEDIAN_IMPS", null, null, "Кубок", TournamentStatus.CREATED, false),
                new TournamentPlayers(List.of(bob), List.of()));
        when(tournaments.getCurrentTournaments(ownerId)).thenReturn(new CurrentTournamentsDto(null, switched));
        assertFalse(session.handleMessage(callback(pairs), client));
        String title = lastMessage().getText();
        assertTrue(title.startsWith("Турнир: Кубок\n"));
        assertTrue(title.endsWith("\nПары: 0"));
        assertFalse(session.handleMessage(callback(playerSettings), client));
        assertEquals(title, lastMessage().getText());
        String currentPairs = buttonEnding(":pairs");
        when(tournaments.getCurrentTournaments(ownerId)).thenReturn(new CurrentTournamentsDto(null, null));
        assertTrue(session.handleMessage(callback(currentPairs), client));
        assertTrue(lastMessage().getText().contains("нет текущего турнира"));
        assertTrue(sentMessages().stream().noneMatch(sent -> sent.getText().contains(playerTournament.toString())
                || sent.getText().contains(directorTournament.toString())));
    }

    @Test
    public void unregisteredUsersCanOpenCurrentWithoutQueryingTournamentData() throws Exception {
        UserIdentityService identities = mock(UserIdentityService.class);
        MainCommandHandler dispatcher = new MainCommandHandler(List.of(new GetCurrentTournamentsHandler(tournaments, tournamentSettings)), identities);

        assertTrue(dispatcher.handle(message("/current"), client, "current").isEmpty());
        assertNull(lastMessage().getReplyMarkup());
        assertTrue(lastMessage().getText().contains("/profile"));
        verify(tournaments, never()).getCurrentTournaments(any());
        assertTrue(TelegramCommandMenu.commandNames(thor.bridge_tournament.core.port.dto.UserTournamentContextDto.unregistered())
                .contains(TelegramCommand.CURRENT));
    }

    @Test
    public void creationRejectsUnsupportedScoringAndBlankName() throws Exception {
        UserSession session = new TournamentCreationHandler(tournaments).handle(message("/create"), client, ownerId).orElseThrow();
        assertFalse(session.handleMessage(message("abc"), client));
        assertFalse(session.handleMessage(message("IMP"), client));
        assertFalse(session.handleMessage(message("   "), client));
        verify(tournaments, never()).createTournament(any(), anyString(), anyString());
        assertTrue(session.handleMessage(message("Club"), client));
        verify(tournaments).createTournament(ownerId, "IMP", "Club");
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

    private UserSession openDirectorSelection() throws TelegramApiException {
        when(tournaments.getAllPlayers(ownerId)).thenReturn(new TournamentPlayers(List.of(), List.of(), selectedTournament));
        return new AddTournamentDirectorHandler(tournaments, users)
                .handle(message("/addtd"), client, ownerId).orElseThrow();
    }

    @Test
    public void userSelectionSupportsPaginationAndIgnoresInvalidInput() throws Exception {
        List<UserDto> candidates = IntStream.range(0, 20)
                .mapToObj(i -> new UserDto(UUID.randomUUID(), null, "Игрок %02d".formatted(i), "Иванов", null)).toList();
        when(users.getAllPlayers()).thenReturn(candidates);
        UserSession session = openDirectorSelection();
        assertFalse(session.handleMessage(message("не кнопка"), client));
        assertFalse(session.handleMessage(message("Иванов"), client));
        String next = buttonEnding(":page:1");
        assertFalse(session.handleMessage(callback(next.replace("page:1", "page:9999")), client));
        assertFalse(session.handleMessage(callback(next), client));
        assertTrue(lastMessage().getText().contains("Страница 2 из 3"));
        assertTrue(buttons().stream().allMatch(button -> button.getCallbackData().getBytes(StandardCharsets.UTF_8).length <= 64));
        assertTrue(session.handleMessage(callback(userButton(candidates.get(12))), client));
        verify(tournaments).inviteTournamentDirector(ownerId, candidates.get(12).id(), selectedTournament);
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
        assertFalse(handler.canHandle("LEAVE"));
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
    public void directorCanRepeatAnExistingPairInReverseOrderToRestoreBindings() throws Exception {
        UUID tournament = UUID.randomUUID();
        PairDto pair = new PairDto(UUID.randomUUID(), alice, bob);
        when(tournaments.getAllPlayers(ownerId)).thenReturn(new TournamentPlayers(List.of(), List.of(pair), tournament));
        when(tournaments.addPairWithRegistration(ownerId, tournament, bob, alice))
                .thenReturn(new TournamentService.PairRegistrationResult(pair.id(), true, 2));
        UserSession session = new AddTournamentPairByDirectorHandler(tournaments, users)
                .handle(message("/addtournamentpair"), client, ownerId).orElseThrow();
        assertFalse(session.handleMessage(message(bob.surname()), client));
        assertFalse(session.handleMessage(callback(userButton(bob)), client));
        assertFalse(session.handleMessage(message(alice.surname()), client));
        assertTrue(session.handleMessage(callback(userButton(alice)), client));
        verify(tournaments).addPairWithRegistration(ownerId, tournament, bob, alice);
        assertTrue(lastMessage().getText().contains("2 из 2"));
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

    @ParameterizedTest
    @CsvSource({"true,true", "true,false", "false,true"})
    public void directorCanRegisterEitherOrBothPartnersUsingTheExistingProfileForm(boolean registerFirst, boolean registerSecond)
            throws Exception {
        UUID tournamentId = UUID.randomUUID();
        when(tournaments.getAllPlayers(ownerId)).thenReturn(new TournamentPlayers(List.of(), List.of(), tournamentId));
        doReturn(List.of(bob)).when(users).findByUsername(IdentityProvider.TELEGRAM, "existing", tournamentId);
        UserSession session = new AddTournamentPairByDirectorHandler(tournaments, users)
                .handle(message("/addtournamentpair"), client, ownerId).orElseThrow();

        String firstButton = registerPlayerButton();
        if (registerFirst) {
            assertFalse(session.handleMessage(callback(firstButton), client));
            assertFalse(session.handleMessage(message("Иван"), client));
            assertFalse(session.handleMessage(message("Иванов"), client));
            assertFalse(session.handleMessage(message("-"), client));
        } else {
            assertFalse(session.handleMessage(message("@existing"), client));
        }
        assertTrue(lastMessage().getText().contains("Укажите второго игрока"));
        String secondButton = registerPlayerButton();
        assertNotEquals(firstButton, secondButton);
        assertFalse(session.handleMessage(callback(firstButton), client));
        verify(tournaments, never()).addPairWithRegistration(any(), any(), any(), any());
        verify(users, never()).register(any());
        if (registerSecond) {
            assertFalse(session.handleMessage(callback(secondButton), client));
            assertFalse(session.handleMessage(message("Пётр"), client));
            assertFalse(session.handleMessage(message("Петров"), client));
            assertTrue(session.handleMessage(message("2"), client));
        } else {
            assertTrue(session.handleMessage(message("@existing"), client));
        }
        assertTrue(lastMessage().getText().contains("Пара добавлена"));
        assertTrue(session.handleMessage(message("2"), client));
        verify(tournaments, times(1)).addPairWithRegistration(ownerId, tournamentId,
                registerFirst ? new UserDto(null, null, "Иван", "Иванов", null) : bob,
                registerSecond ? new UserDto(null, null, "Пётр", "Петров", 2d) : bob);
        verify(tournaments, never()).addPair(any(), any(), any());
    }

    private String registerPlayerButton() {
        return buttons().stream().filter(button -> button.getText().equals("Зарегистрировать"))
                .findFirst().orElseThrow().getCallbackData();
    }

    @Test
    public void directorMustConfirmRemovalOfAPairWithUnplayedMeetings() throws Exception {
        var noUsername = new UserDto(alice.id(), null, alice.name(), alice.surname(), alice.sportCategory());
        PairDto pair = new PairDto(UUID.randomUUID(), noUsername, bob);
        PlayerRemoval removal = new PlayerRemoval(UUID.randomUUID(), noUsername.id(), pair,
                Set.of(new Placement(1, 1, 0, pair.id(), UUID.randomUUID(), false)));
        when(tournaments.getAllPlayers(ownerId)).thenReturn(new TournamentPlayers(List.of(owner), List.of(pair)));
        when(tournaments.previewPlayerRemoval(ownerId, noUsername.id())).thenReturn(removal);
        when(tournaments.removePlayer(ownerId, removal)).thenReturn(List.of(noUsername, bob));
        UserSession session = new RemoveTournamentPlayerHandler(tournaments, users)
                .handle(message("/removeplayer"), client, ownerId).orElseThrow();
        String selection = userButton(noUsername);
        assertFalse(session.handleMessage(callback(selection), client));
        assertTrue(lastMessage().getText().contains("Назначений к удалению: 1"));
        assertFalse(session.handleMessage(callback(selection), client));
        assertTrue(session.handleMessage(callback(buttonEnding(":cancel")), client));
        verify(tournaments, never()).removePlayer(ownerId, removal);

        session = new RemoveTournamentPlayerHandler(tournaments, users)
                .handle(message("/removeplayer"), client, ownerId).orElseThrow();
        assertFalse(session.handleMessage(callback(userButton(noUsername)), client));
        assertTrue(session.handleMessage(callback(buttonEnding(":confirm")), client));
        verify(tournaments).removePlayer(ownerId, removal);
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
        verify(tournaments, never()).previewPlayerRemoval(any(), any());
        assertTrue(buttons().stream().noneMatch(button -> button.getCallbackData().endsWith(alice.id().toString())));
    }

    @Test
    public void startRequiresItsOwnConfirmationAndRunsOnlyOnce() throws Exception {
        UUID tournament = UUID.randomUUID();
        when(tournaments.getStartOptions(ownerId)).thenReturn(new TournamentPlayers(List.of(alice), List.of(), tournament));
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

    @Test
    public void startUsesTheTournamentFromThePromptEvenWhenMovementIsAlreadyPlanned() throws Exception {
        UUID tournament = UUID.randomUUID();
        when(tournaments.getStartOptions(ownerId)).thenReturn(new TournamentPlayers(List.of(), List.of(), tournament));
        UserSession session = new StartTournamentHandler(tournaments)
                .handle(message("/starttournament"), client, ownerId).orElseThrow();
        assertEquals(List.of("Начать турнир", "Отмена"), selectionButtons(client).stream().map(InlineKeyboardButton::getText).toList());
        Update foreign = callback(buttonEnding(":start"));
        foreign.getCallbackQuery().setFrom(new User(42L, "Другой", false));
        assertFalse(session.handleMessage(foreign, client));
        verify(tournaments, never()).startTournament(any(), any());
        assertTrue(session.handleMessage(callback(buttonEnding(":start")), client));
        verify(tournaments).startTournament(ownerId, tournament);
    }

    @Test
    public void boardDialogValidatesInputAndPassesDatabaseIdToService() throws Exception {
        UserIdentityService identities = mock(UserIdentityService.class);
        TournamentContextDto tournament = new TournamentContextDto(UUID.randomUUID(), TournamentStatus.CREATED, false);
        when(identities.resolve(any(), isNull())).thenReturn(Optional.of(ownerId));
        when(identities.getTournamentContexts(any())).thenAnswer(call -> Map.of(call.<List<?>>getArgument(0).getFirst(),
                new UserTournamentContextDto(ownerId, null, tournament)));
        MainCommandHandler dispatcher = dispatcherForMenu(identities, TournamentCommandMenus::tournamentMenu,
                new AddTournamentBoardHandler(tournaments));
        UserSession session = openDirectorSection(dispatcher, client, TournamentMenu.DIRECTOR_DEALS);
        assertFalse(session.handleMessage(menuAction(client, TelegramCommand.ADD_TOURNAMENT_BOARD.getName()), client));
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
        UserSession session = openDirectorSelection();
        assertFalse(session.handleMessage(message("  иВаНоВа  "), client));
        assertTrue(buttons().stream().anyMatch(button -> button.getCallbackData().endsWith(alice.id().toString())));
        assertTrue(buttons().stream().anyMatch(button -> button.getCallbackData().endsWith(another.id().toString())));
        String oldSelection = userButton(alice);
        verify(tournaments, never()).inviteTournamentDirector(any(), any(), any());
        assertFalse(session.handleMessage(message("Петров"), client));
        assertFalse(session.handleMessage(callback(oldSelection), client));
        assertTrue(session.handleMessage(callback(userButton(bob)), client));
        verify(tournaments).inviteTournamentDirector(ownerId, bob.id(), selectedTournament);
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
    public void addDirectorOffersAnAlreadyAssignedDirectorAnotherInvitation() throws Exception {
        when(tournaments.getTds(ownerId)).thenReturn(List.of(owner, bob));
        UserSession session = openDirectorSelection();
        assertFalse(session.handleMessage(message("@owner"), client));
        assertTrue(sentMessages().stream().anyMatch(sent -> sent.getText().contains("уже судите этот турнир")));
        assertFalse(session.handleMessage(message("Петров"), client));
        assertTrue(session.handleMessage(callback(userButton(bob)), client));
        verify(tournaments, never()).inviteTournamentDirector(ownerId, ownerId, selectedTournament);
        verify(tournaments).inviteTournamentDirector(ownerId, bob.id(), selectedTournament);
        assertTrue(lastMessage().getText().contains("Судья добавлен"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void registeringAgainRestoresTheBindingWithoutCreatingOrChangingAPair(boolean paired) throws Exception {
        TournamentSummaryDto tournament = new TournamentSummaryDto(UUID.randomUUID(), "Клуб");
        TournamentPlayers roster = paired ? new TournamentPlayers(List.of(), List.of(new PairDto(UUID.randomUUID(), alice, bob)))
                : new TournamentPlayers(List.of(alice), List.of());
        when(tournaments.getRecentTournaments()).thenReturn(List.of(tournament));
        when(tournaments.getRegistrationPlayers(tournament.id())).thenReturn(roster);
        when(tournaments.restorePlayerBinding(tournament.id(), alice.id())).thenReturn(true);
        UserSession session = new AddTournamentPairHandler(tournaments, users)
                .handle(message("/participation"), client, alice.id()).orElseThrow();

        assertTrue(session.handleMessage(callback(buttonEnding(":tournament:" + tournament.id())), client));
        assertTrue(lastMessage().getText().contains("Привязка турнира восстановлена"));
        verify(tournaments, never()).joinTournament(any(), any(), any());
        verify(tournaments, never()).addPair(any(), any(), any());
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

    public static MainCommandHandler dispatcherForMenu(UserIdentityService identities,
            java.util.function.Function<TournamentCommandMenus, CommandHandler> group, CommandHandler... options) {
        return dispatcherForMenu(identities, false, group, options);
    }

    public static MainCommandHandler dispatcherForMenu(UserIdentityService identities, boolean askLookupMode,
            java.util.function.Function<TournamentCommandMenus, CommandHandler> group, CommandHandler... options) {
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        for (CommandHandler action : options) {
            beans.addBean(action.getName(), action);
        }
        UserSettingsService settings = mock(UserSettingsService.class);
        String key = SettingKey.ASK_BOARD_LOOKUP_MODE.name();
        BooleanUserSetting definition = (BooleanUserSetting) new ServiceConfig().userSettingsRegistry().get(SettingKey.ASK_BOARD_LOOKUP_MODE);
        doReturn(new UserSettingDto<>(definition, askLookupMode))
                .when(settings).getSetting(any(UUID.class), eq(key));
        TournamentCommandMenus menus = new TournamentCommandMenus(beans.getBeanProvider(CommandHandler.class), identities, settings);
        List<CommandHandler> handlers = new java.util.ArrayList<>(List.of(options));
        CommandHandler menu = group.apply(menus);
        handlers.removeIf(handler -> handler.getCommand() == menu.getCommand());
        handlers.addFirst(menu);
        return new MainCommandHandler(handlers, identities);
    }

    public static Update menuAction(TelegramClient client, String action) {
        return callback(selectionButton(client, ":menu:" + action));
    }

    public static UserSession openDirectorSection(MainCommandHandler dispatcher, TelegramClient client, TournamentMenu section)
            throws Exception {
        UserSession session = dispatcher.handle(message("/tournament"), client, "tournament").orElseThrow();
        assertFalse(session.handleMessage(menuAction(client, section.getCommand().getName()), client));
        return session;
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
