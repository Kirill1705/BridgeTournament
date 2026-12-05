package thor.bridge_tournament.presentation.telegram;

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
import java.util.Set;
import java.util.UUID;
import java.io.File;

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
        var report = new TournamentReportDto(new TournamentResultsDto(new TournamentDto(UUID.randomUUID(), author, List.of(author), "MP", 8, 4,
                "Club", TournamentStatus.PRELIMINARY_RESULTS, true), List.of()), List.of(), List.of());
        File file = Files.createTempFile(directory, "report-", ".html").toFile();
        when(results.getReport(author, scoring)).thenReturn(report);
        when(creator.create(report)).thenReturn(file);
        when(client.execute(any(SendDocument.class))).thenAnswer(invocation -> {
            SendDocument document = (SendDocument) invocation.getArgument(0);
            assertEquals("100", document.getChatId());
            assertEquals("tournament-results.html", document.getDocument().getMediaName());
            assertTrue(file.isFile(), "Temporary file must exist until Telegram receives it");
            if (failDelivery) throw new TelegramApiException("Delivery failed");
            return null;
        });
        UserSession session = handler("tournamentresults").handle(message("/tournamentresults"), client, author).orElseThrow();
        assertEquals(List.of("Как в турнире", "IMP", "MP"), selectionButtons(client).stream().map(button -> button.getText()).toList());
        verify(results).getTournamentChoices(author);
        verifyNoMoreInteractions(results, creator);
        String selected = selectionButton(client, ":" + choice);
        if (failDelivery) {
            RuntimeException failure = assertThrows(RuntimeException.class, () -> session.handleMessage(callback(selected), client));
            assertInstanceOf(TelegramApiException.class, failure.getCause());
        } else {
            assertTrue(session.handleMessage(callback(selected), client));
            assertTrue(session.handleMessage(callback(selected), client));
        }
        assertFalse(file.exists());
        verify(results).getReport(author, scoring);
        verify(creator).create(report);
        verify(client, times(2)).execute(any(SendMessage.class));
        verifyNoMoreInteractions(results, creator);
    }

    @ParameterizedTest
    @ValueSource(strings = {"preliminaryresults", "finishtournament"})
    public void lifecycleCommandsResolveAuthorsInternalUuidAndPassItAsDirector(String command) throws Exception {
        UserIdentityService identities = mock(UserIdentityService.class);
        when(identities.resolve(any(), isNull())).thenReturn(Optional.of(author));
        var dispatcher = new MainCommandHandler(List.of(handler(command)), identities);
        assertTrue(dispatcher.handle(message("/" + command), client, command).isEmpty());
        if (command.equals("preliminaryresults")) verify(tournaments).setPreliminaryResultsStatus(author);
        else verify(tournaments).finishTournament(author);
        verifyNoMoreInteractions(tournaments);
        verify(client).execute(any(SendMessage.class));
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
    public void onlyTheFullReportIsRegisteredAndHelpUsesTheNewName() throws Exception {
        List<CommandHandler> handlers = List.of(handler("tournamentresults"));
        assertTrue(handlers.getFirst().canHandle("TOURNAMENTRESULTS"));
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
        CommandHandler handler = handler("tournamentresults");
        handler.handle(message("/tournamentresults"), client, author).orElseThrow();
        String stale = selectionButton(client, ":MP");
        UserSession session = handler.handle(message("/tournamentresults"), client, author).orElseThrow();
        String selected = selectionButton(client, ":MP");
        Update foreign = callback(selected);
        foreign.getCallbackQuery().setFrom(new User(123L, "Другой", false));
        assertFalse(session.handleMessage(callback(stale), client));
        assertFalse(session.handleMessage(foreign, client));
        assertFalse(session.handleMessage(message("MP"), client));
        verify(results, times(2)).getTournamentChoices(author);
        verifyNoMoreInteractions(results, creator);

        DomainValidationException denied = new DomainValidationException("Результаты ещё недоступны");
        when(results.getReport(author, Optional.of(CountType.MP))).thenThrow(denied);
        assertSame(denied, assertThrows(DomainValidationException.class, () -> session.handleMessage(callback(selected), client)));
        verify(client, never()).execute(any(SendDocument.class));
        verifyNoInteractions(creator);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void selectedTournamentErrorsAreReportedWithoutSwitchingToTheOtherBinding(boolean teamReport) throws Exception {
        TournamentTeamService teams = mock(TournamentTeamService.class);
        UUID playerId = UUID.randomUUID();
        List<TournamentChoiceDto> choices = List.of(new TournamentChoiceDto(playerId, "Клуб", false),
                new TournamentChoiceDto(UUID.randomUUID(), "Кубок", true));
        DomainValidationException denied = new DomainValidationException("Результаты ещё недоступны");
        when(results.getTournamentChoices(author)).thenReturn(choices);
        when(teams.getTournamentChoices(author)).thenReturn(choices);
        when(results.getReport(author, playerId, Optional.of(CountType.MP))).thenThrow(denied);
        when(teams.getReport(author, playerId, Optional.of(CountType.MP))).thenThrow(denied);
        CommandHandler handler = teamReport ? new TournamentTeamCommands().teamResults(teams, creator) : handler("tournamentresults");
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
        when(teams.resultTournamentId(author)).thenReturn(tournamentId);
        when(teams.getReport(author, tournamentId, Optional.of(CountType.MP))).thenReturn(report);
        when(creator.create(report)).thenReturn(file);

        UserSession session = new TournamentTeamCommands().teamResults(teams, creator)
                .handle(message("/teamresults"), client, author).orElseThrow();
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
                .thenReturn(new TournamentTeamService.RegistrationOptions(tournament, null, List.of(first, second)));
        when(teams.register(author, Role.DIRECTOR, tournament, first.id(), second.id(), "Новая", Set.of())).thenReturn(List.of(old));
        when(teams.register(author, Role.DIRECTOR, tournament, first.id(), second.id(), "Новая", Set.of(old.id())))
                .thenReturn(List.of(changed));
        when(teams.register(author, Role.DIRECTOR, tournament, first.id(), second.id(), "Новая", Set.of(changed.id())))
                .thenReturn(List.of());

        UserSession session = new TournamentTeamCommands().addTeamByTd(teams)
                .handle(message("/addteambytd"), client, author).orElseThrow();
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

    private CommandHandler handler(String command) {
        return switch (command) {
            case "preliminaryresults" -> new SetPreliminaryResultsStatusHandler(tournaments);
            case "finishtournament" -> new FinishTournamentHandler(tournaments);
            case "tournamentresults" -> new GetTournamentResultsHandler(results, creator);
            default -> throw new IllegalArgumentException(command);
        };
    }
}
