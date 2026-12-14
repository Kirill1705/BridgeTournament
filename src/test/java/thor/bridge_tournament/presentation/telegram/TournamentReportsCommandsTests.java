package thor.bridge_tournament.presentation.telegram;

import thor.bridge_tournament.core.port.dto.UserTournamentContextDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentContextDto;
import thor.bridge_tournament.presentation.telegram.handler.TournamentCommandMenus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.telegram.telegrambots.meta.api.methods.send.SendDocument;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.domain.tournament.CountType;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.exception.TournamentStateException;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentChoiceDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentTeamDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TeamTournamentReportDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentReportDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentResultsDto;
import thor.bridge_tournament.core.port.input.TournamentResultService;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.input.TournamentTeamService;
import thor.bridge_tournament.core.port.input.TournamentTeamService.Role;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.presentation.html.HtmlProtocolCreator;
import thor.bridge_tournament.presentation.telegram.exception.ExceptionHandler;
import thor.bridge_tournament.presentation.telegram.handler.*;
import thor.bridge_tournament.presentation.telegram.handler.CommandHandler;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.io.File;

import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.dispatcherForMenu;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.menuAction;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.*;

public class TournamentReportsCommandsTests {
    private final UUID author = UUID.randomUUID();
    private final TelegramClient client = mock(TelegramClient.class);
    private final TournamentResultService results = mock(TournamentResultService.class);
    private final TournamentService tournaments = mock(TournamentService.class);
    private final HtmlProtocolCreator creator = mock(HtmlProtocolCreator.class);
    @TempDir private Path directory;

    @ParameterizedTest
    @CsvSource({"default,false", "MEDIAN_IMPS,false", "MP,false", "MP,true"})
    public void reportUsesChosenScoringAndDeletesTemporaryFileEvenWhenDeliveryFails(String choice, boolean failDelivery) throws Exception {
        Optional<CountType> scoring = choice.equals("default") ? Optional.empty() : Optional.of(CountType.valueOf(choice));
        UUID tournamentId = UUID.randomUUID();
        var report = new TournamentReportDto(new TournamentResultsDto(new TournamentDto(tournamentId, author, List.of(author), "MP", 8, 4,
                "Club", TournamentStatus.PRELIMINARY_RESULTS, true), List.of()), List.of(), List.of());
        File file = Files.createTempFile(directory, "report-", ".html").toFile();
        when(results.getReport(author, tournamentId, scoring)).thenReturn(report);
        when(creator.create(report)).thenReturn(file);
        when(client.execute(any(SendDocument.class))).thenAnswer(invocation -> {
            SendDocument document = (SendDocument) invocation.getArgument(0);
            assertEquals("100", document.getChatId());
            assertEquals("tournament-results.html", document.getDocument().getMediaName());
            assertTrue(file.isFile(), "Temporary file must exist until Telegram receives it");
            if (failDelivery) throw new TelegramApiException("Delivery failed");
            return null;
        });
        UserIdentityService identities = reportIdentities(new TournamentContextDto(tournamentId, TournamentStatus.PRELIMINARY_RESULTS, true), null);
        UserSession session = new TournamentReportCommands().pairResults(results, creator, identities)
                .handle(message("/tournamentresults"), client, author).orElseThrow();
        assertEquals(List.of("Как в турнире", "IMP", "MP"), selectionButtons(client).stream().map(button -> button.getText()).toList());
        verifyNoInteractions(results, creator);
        String selected = selectionButton(client, ":" + choice);
        if (failDelivery) {
            RuntimeException failure = assertThrows(RuntimeException.class, () -> session.handleMessage(callback(selected), client));
            assertInstanceOf(TelegramApiException.class, failure.getCause());
        } else {
            assertTrue(session.handleMessage(callback(selected), client));
            assertTrue(session.handleMessage(callback(selected), client));
        }
        assertFalse(file.exists());
        verify(results).getReport(author, tournamentId, scoring);
        verify(creator).create(report);
        verify(client, times(2)).execute(any(SendMessage.class));
        verifyNoMoreInteractions(results, creator);
    }

    @ParameterizedTest
    @ValueSource(strings = {"preliminaryresults", "finishtournament"})
    public void lifecycleCommandsResolveAuthorsInternalUuidAndPassItAsDirector(String command) throws Exception {
        UserIdentityService identities = mock(UserIdentityService.class);
        when(identities.resolve(any(), isNull())).thenReturn(Optional.of(author));
        TournamentStatus status = command.equals("preliminaryresults") ? TournamentStatus.STARTED : TournamentStatus.PRELIMINARY_RESULTS;
        UserTournamentContextDto context = new UserTournamentContextDto(author, null,
                new TournamentContextDto(UUID.randomUUID(), status, false));
        when(identities.getTournamentContexts(any())).thenReturn(java.util.Map.of(
                new thor.bridge_tournament.core.domain.identity.ExternalIdentity(thor.bridge_tournament.core.domain.identity.IdentityProvider.TELEGRAM, "5000000001"), context));
        MainCommandHandler dispatcher = dispatcherForMenu(identities, TournamentCommandMenus::tournamentMenu, handler(command));
        UserSession session = TournamentCommandsTests.openDirectorSection(dispatcher, client, TournamentMenu.STATUS);
        assertTrue(session.handleMessage(menuAction(client, command), client));
        if (command.equals("preliminaryresults")) verify(tournaments).setPreliminaryResultsStatus(author);
        else verify(tournaments).finishTournament(author);
        verifyNoMoreInteractions(tournaments);
        verify(client, times(3)).execute(any(SendMessage.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"preliminaryresults", "finishtournament"})
    public void rejectedLifecycleOperationDoesNotSendSuccess(String command) {
        boolean publish = command.equals("preliminaryresults");
        TournamentStateException.Operation operation = publish ? TournamentStateException.Operation.PUBLISH_RESULTS
                : TournamentStateException.Operation.FINISH;
        TournamentStatus status = publish ? TournamentStatus.CREATED : TournamentStatus.STARTED;
        TournamentStateException denied = new TournamentStateException(UUID.randomUUID(), status, operation);
        doThrow(denied).when(tournaments).setPreliminaryResultsStatus(author);
        doThrow(denied).when(tournaments).finishTournament(author);
        assertSame(denied, assertThrows(TournamentStateException.class, () -> handler(command).handle(message("/" + command), client, author)));
        assertEquals(publish ? "Сначала запустите турнир." : "Чтобы завершить турнир, сначала опубликуйте предварительные результаты.",
                new ExceptionHandler().handle(denied));
        verifyNoInteractions(client, creator);
    }

    @Test
    public void reportMenuIsPublicToPlayersAndHidesTeamResultsWhenTheSettingIsOff() throws Exception {
        TournamentContextDto finished = new TournamentContextDto(UUID.randomUUID(), TournamentStatus.FINISHED, true, false, true, true);
        UserIdentityService identities = reportIdentities(finished, null);
        TournamentReportCommands reports = new TournamentReportCommands();
        MainCommandHandler dispatcher = dispatcherForMenu(identities, TournamentCommandMenus::tournamentResultsMenu,
                reports.pairResults(results, creator, identities), reports.teamResults(mock(TournamentTeamService.class), creator, identities));
        List<CommandHandler> handlers = dispatcher.getHandlers();
        assertTrue(handlers.getFirst().canHandle("TOURNAMENTRESULTS"));
        dispatcher.handle(message("/tournamentresults"), client, "tournamentresults").orElseThrow();
        assertEquals(List.of("Результаты турнира"), selectionButtons(client).stream().map(button -> button.getText()).toList());
        assertTrue(handlers.stream().noneMatch(handler -> handler.canHandle("pairresults") || handler.canHandle("teamresults")));
        for (String removed : List.of("extendedresults", "tournamentprotocols", "personalresults", "personalresultsbytd")) {
            assertTrue(TelegramCommand.fromName(removed).isEmpty());
            assertTrue(handlers.stream().noneMatch(handler -> handler.canHandle(removed)));
        }
        new HelpCommandHandler(handlers).handle(message("/help"), client, author);
        verify(client).execute(argThat((SendMessage sent) -> sent.getText().contains("/tournamentresults")
                && !sent.getText().contains("/extendedresults") && !sent.getText().contains("/personalresults")));
    }

    @Test
    public void callbackChecksReportAccessAndIgnoresStaleOrForeignButtons() throws Exception {
        UUID tournamentId = UUID.randomUUID();
        UserIdentityService identities = reportIdentities(new TournamentContextDto(tournamentId, TournamentStatus.PRELIMINARY_RESULTS, false), null);
        CommandHandler handler = new TournamentReportCommands().pairResults(results, creator, identities);
        handler.handle(message("/tournamentresults"), client, author).orElseThrow();
        String stale = selectionButton(client, ":MP");
        UserSession session = handler.handle(message("/tournamentresults"), client, author).orElseThrow();
        String selected = selectionButton(client, ":MP");
        Update foreign = callback(selected);
        foreign.getCallbackQuery().setFrom(new User(123L, "Другой", false));
        assertFalse(session.handleMessage(callback(stale), client));
        assertFalse(session.handleMessage(foreign, client));
        assertFalse(session.handleMessage(message("MP"), client));
        verifyNoInteractions(results, creator);

        DomainValidationException denied = new DomainValidationException("Результаты ещё недоступны");
        when(results.getReport(author, tournamentId, Optional.of(CountType.MP))).thenThrow(denied);
        assertSame(denied, assertThrows(DomainValidationException.class, () -> session.handleMessage(callback(selected), client)));
        verify(client, never()).execute(any(SendDocument.class));
        verifyNoInteractions(creator);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void selectedTournamentErrorsAreReportedWithoutSwitchingToTheOtherBinding(boolean teamReport) throws Exception {
        TournamentTeamService teams = mock(TournamentTeamService.class);
        UUID playerId = UUID.randomUUID();
        UUID directorId = UUID.randomUUID();
        List<TournamentChoiceDto> choices = List.of(new TournamentChoiceDto(playerId, "Клуб", false),
                new TournamentChoiceDto(directorId, "Кубок", true));
        DomainValidationException denied = new DomainValidationException("Результаты ещё недоступны");
        when(results.getTournamentChoices(author)).thenReturn(choices);
        when(teams.getTournamentChoices(author)).thenReturn(choices);
        when(results.getReport(author, playerId, Optional.of(CountType.MP))).thenThrow(denied);
        when(teams.getReportIfTeamsEnabled(author, playerId, Optional.of(CountType.MP))).thenThrow(denied);
        UserIdentityService identities = reportIdentities(new TournamentContextDto(playerId, TournamentStatus.PRELIMINARY_RESULTS, false, true, true),
                new TournamentContextDto(directorId, TournamentStatus.STARTED, false, true, true));
        TournamentReportCommands reports = new TournamentReportCommands();
        CommandHandler handler = teamReport ? reports.teamResults(teams, creator, identities) : reports.pairResults(results, creator, identities);
        UserSession session = handler.handle(message(teamReport ? "/teamresults" : "/tournamentresults"), client, author).orElseThrow();
        assertEquals(List.of("Игрок — Клуб", "Судья — Кубок"), selectionButtons(client).stream().map(button -> button.getText()).toList());
        assertFalse(session.handleMessage(callback(selectionButton(client, ":0")), client));
        assertSame(denied, assertThrows(DomainValidationException.class,
                () -> session.handleMessage(callback(selectionButton(client, ":MP")), client)));
        verify(teams, never()).resultTournamentId(author);
        verify(results, never()).getReport(eq(author), any());
        verify(client, never()).execute(any(SendDocument.class));
    }

    @Test
    public void teamReportSharesScoringFlowAndSendsOnlyTeamNamesToTheChat() throws Exception {
        TournamentTeamService teams = mock(TournamentTeamService.class);
        UUID tournamentId = UUID.randomUUID();
        TournamentTeamDto team = new TournamentTeamDto(UUID.randomUUID(), "Команда А", teamPair(), teamPair());
        TournamentDto tournament = new TournamentDto(tournamentId, author, List.of(author), CountType.MP.name(),
                null, null, "Командник", TournamentStatus.FINISHED, false);
        TeamTournamentReportDto report = new TeamTournamentReportDto(tournament, List.of(team),
                List.of(new TeamTournamentReportDto.Standing(1, team, 12)), List.of(), List.of());
        File file = Files.createTempFile(directory, "teams-", ".html").toFile();
        when(teams.getReportIfTeamsEnabled(author, tournamentId, Optional.of(CountType.MP))).thenReturn(report);
        when(creator.create(report)).thenReturn(file);

        UserIdentityService identities = reportIdentities(new TournamentContextDto(UUID.randomUUID(), TournamentStatus.FINISHED, false),
                new TournamentContextDto(tournamentId, TournamentStatus.FINISHED, false, true, true));
        TournamentReportCommands reports = new TournamentReportCommands();
        MainCommandHandler dispatcher = dispatcherForMenu(identities, TournamentCommandMenus::tournamentResultsMenu,
                reports.pairResults(results, creator, identities), reports.teamResults(teams, creator, identities));
        UserSession session = dispatcher.handle(message("/tournamentresults"), client, "tournamentresults").orElseThrow();
        assertEquals(List.of("Результаты турнира", "Командные результаты"),
                selectionButtons(client).stream().map(button -> button.getText()).toList());
        assertFalse(session.handleMessage(menuAction(client, "teamresults"), client));
        assertEquals(List.of("Как в турнире", "IMP", "MP"), selectionButtons(client).stream().map(button -> button.getText()).toList());
        assertTrue(session.handleMessage(callback(selectionButton(client, ":MP")), client));

        List<Object> sent = mockingDetails(client).getInvocations().stream().map(invocation -> invocation.getArguments()[0]).toList();
        assertTrue(sent.stream().anyMatch(value -> value instanceof SendMessage message && message.getText().contains("Команда А — 12 MP")
                && !message.getText().contains(team.firstPair().firstPlayer().surname())));
        assertTrue(sent.stream().anyMatch(value -> value instanceof SendDocument document
                && document.getDocument().getMediaName().equals("team-tournament-results.html")));
        assertFalse(file.exists());
    }

    @Test
    public void directorTeamRegistrationRequiresFreshConfirmationForChangedTeams() throws Exception {
        TournamentTeamService teams = mock(TournamentTeamService.class);
        UUID tournament = UUID.randomUUID();
        PairDto first = teamPair();
        PairDto second = teamPair();
        TournamentTeamDto old = new TournamentTeamDto(UUID.randomUUID(), "Старая", first, teamPair());
        TournamentTeamDto changed = new TournamentTeamDto(UUID.randomUUID(), "Другая", second, teamPair());
        when(teams.registrationOptions(author, Role.DIRECTOR))
                .thenReturn(new TournamentTeamService.RegistrationOptions(tournament, null, List.of(first, second), true));
        when(teams.register(author, Role.DIRECTOR, tournament, first.id(), second.id(), "Новая", Set.of())).thenReturn(List.of(old));
        when(teams.register(author, Role.DIRECTOR, tournament, first.id(), second.id(), "Новая", Set.of(old.id())))
                .thenReturn(List.of(changed));
        when(teams.register(author, Role.DIRECTOR, tournament, first.id(), second.id(), "Новая", Set.of(changed.id())))
                .thenReturn(List.of());

        UserSession session = new TournamentTeamCommands().addTeamByTd(teams)
                .handle(message("/addteambytd"), client, author).orElseThrow();
        verify(client).execute(argThat((SendMessage sent) -> sent.getText().contains("Командное движение уже запланировано")));
        assertFalse(session.handleMessage(callback(selectionButton(client, first.id().toString())), client));
        assertFalse(session.handleMessage(callback(selectionButton(client, second.id().toString())), client));
        assertFalse(session.handleMessage(message("Новая"), client));
        String oldYes = selectionButton(client, ":yes");
        assertFalse(session.handleMessage(callback(oldYes), client));
        assertFalse(session.handleMessage(callback(oldYes), client));
        assertTrue(session.handleMessage(callback(selectionButton(client, ":yes")), client));
        verify(teams).register(author, Role.DIRECTOR, tournament, first.id(), second.id(), "Новая", Set.of(old.id()));
        verify(teams).register(author, Role.DIRECTOR, tournament, first.id(), second.id(), "Новая", Set.of(changed.id()));
    }

    private PairDto teamPair() {
        return new PairDto(UUID.randomUUID(), new UserDto(UUID.randomUUID(), null, "Имя", "Фамилия", null),
                new UserDto(UUID.randomUUID(), null, "Имя", "Партнёр", null));
    }

    private UserIdentityService reportIdentities(TournamentContextDto player, TournamentContextDto director) {
        UserIdentityService identities = mock(UserIdentityService.class);
        ExternalIdentity identity = new ExternalIdentity(IdentityProvider.TELEGRAM, "5000000001");
        when(identities.resolve(identity, null)).thenReturn(Optional.of(author));
        when(identities.getTournamentContexts(List.of(identity)))
                .thenReturn(Map.of(identity, new UserTournamentContextDto(author, player, director)));
        return identities;
    }

    private CommandHandler handler(String command) {
        return switch (command) {
            case "preliminaryresults" -> new SetPreliminaryResultsStatusHandler(tournaments);
            case "finishtournament" -> new FinishTournamentHandler(tournaments);
            default -> throw new IllegalArgumentException(command);
        };
    }
}
