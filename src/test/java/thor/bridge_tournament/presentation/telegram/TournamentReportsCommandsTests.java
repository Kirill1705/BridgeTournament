package thor.bridge_tournament.presentation.telegram;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.telegram.telegrambots.meta.api.methods.send.SendDocument;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.port.dto.tournament.TournamentDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentReportDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentResultsDto;
import thor.bridge_tournament.core.port.input.TournamentResultService;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.presentation.html.HtmlProtocolCreator;
import thor.bridge_tournament.presentation.telegram.handler.*;
import thor.bridge_tournament.presentation.telegram.handler.CommandHandler;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.List;
import java.util.UUID;
import java.io.File;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.message;

public class TournamentReportsCommandsTests {
    private final UUID author = UUID.randomUUID();
    private final TelegramClient client = mock(TelegramClient.class);
    private final TournamentResultService results = mock(TournamentResultService.class);
    private final TournamentService tournaments = mock(TournamentService.class);
    private final HtmlProtocolCreator creator = mock(HtmlProtocolCreator.class);
    @TempDir private Path directory;

    @ParameterizedTest
    @CsvSource({"tournamentresults,false", "tournamentresults,true", "extendedresults,false", "extendedresults,true"})
    public void reportUsesAuthorsUuidReadsOnceAndDeletesTemporaryFileEvenWhenDeliveryFails(String command, boolean failDelivery) throws Exception {
        boolean extended = command.equals("extendedresults");
        var report = new TournamentReportDto(new TournamentResultsDto(new TournamentDto(UUID.randomUUID(), author, List.of(author), "MP", 8, 4,
                "Club", TournamentStatus.PRELIMINARY_RESULTS, true), List.of()), List.of(), List.of());
        File file = Files.createTempFile(directory, "report-", ".html").toFile();
        when(results.getReport(author, extended)).thenReturn(report);
        when(creator.create(report)).thenReturn(file);
        when(client.execute(any(SendDocument.class))).thenAnswer(invocation -> {
            SendDocument document = (SendDocument) invocation.getArgument(0);
            assertEquals("100", document.getChatId());
            assertEquals(extended ? "extended-tournament-results.html" : "tournament-results.html", document.getDocument().getMediaName());
            assertTrue(file.isFile(), "Temporary file must exist until Telegram receives it");
            if (failDelivery) throw new TelegramApiException("Delivery failed");
            return null;
        });
        CommandHandler handler = handler(command);
        assertEquals(command, handler.getName());
        assertTrue(handler.canHandle(command.toUpperCase(java.util.Locale.ROOT)));
        assertFalse(handler.canHandle(extended ? "tournamentresults" : "extendedresults"));
        if (failDelivery) {
            assertThrows(TelegramApiException.class, () -> handler.handle(message("/" + command), client, author));
        } else {
            assertTrue(handler.handle(message("/" + command), client, author).isEmpty());
        }
        assertFalse(file.exists());
        verify(results).getReport(author, extended);
        verify(creator).create(report);
        verify(client).execute(any(SendMessage.class));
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
    @ValueSource(strings = {"preliminaryresults", "finishtournament", "tournamentresults", "extendedresults"})
    public void rejectedDomainOperationDoesNotSendSuccessOrCreateFile(String command) {
        var denied = new DomainValidationException("Недопустимое состояние");
        doThrow(denied).when(tournaments).setPreliminaryResultsStatus(author);
        doThrow(denied).when(tournaments).finishTournament(author);
        when(results.getReport(eq(author), anyBoolean())).thenThrow(denied);
        assertSame(denied, assertThrows(DomainValidationException.class, () -> handler(command).handle(message("/" + command), client, author)));
        verifyNoInteractions(client, creator);
    }

    @Test
    public void onlyTheTwoUnifiedReportsAreRegisteredAsCommands() throws Exception {
        List<CommandHandler> handlers = List.of(handler("tournamentresults"), handler("extendedresults"));
        for (String removed : List.of("tournamentprotocols", "personalresults", "personalresultsbytd")) {
            assertTrue(handlers.stream().noneMatch(handler -> handler.canHandle(removed)));
        }
        new HelpCommandHandler(handlers).handle(message("/help"), client, author);
        verify(client).execute(argThat((SendMessage sent) -> sent.getText().contains("/tournamentresults")
                && sent.getText().contains("/extendedresults") && !sent.getText().contains("/personalresults")));
    }

    private CommandHandler handler(String command) {
        return switch (command) {
            case "preliminaryresults" -> new SetPreliminaryResultsStatusHandler(tournaments);
            case "finishtournament" -> new FinishTournamentHandler(tournaments);
            case "tournamentresults" -> new GetTournamentResultsHandler(results, creator);
            default -> new GetExtendedResultsHandler(results, creator);
        };
    }
}
