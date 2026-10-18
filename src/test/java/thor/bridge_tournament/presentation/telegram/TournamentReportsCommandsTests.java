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
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentProtocolDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentResultsDto;
import thor.bridge_tournament.core.port.input.TournamentResultService;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.presentation.html.HtmlProtocolCreator;
import thor.bridge_tournament.presentation.telegram.handler.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.message;

class TournamentReportsCommandsTests {
    private final UUID author = UUID.randomUUID();
    private final TelegramClient client = mock(TelegramClient.class);
    private final TournamentResultService results = mock(TournamentResultService.class);
    private final TournamentService tournaments = mock(TournamentService.class);
    private final HtmlProtocolCreator creator = mock(HtmlProtocolCreator.class);
    @TempDir Path directory;

    @ParameterizedTest
    @CsvSource({"tournamentresults,false", "tournamentresults,true", "tournamentprotocols,false", "tournamentprotocols,true"})
    void reportUsesAuthorsUuidReadsOnceAndDeletesTemporaryFileEvenWhenDeliveryFails(String command, boolean failDelivery) throws Exception {
        var report = new TournamentResultsDto(new TournamentDto(UUID.randomUUID(), author, List.of(author), "MP", 8, 4,
                "Club", TournamentStatus.PRELIMINARY_RESULTS, true), List.of());
        var protocols = List.of(new TournamentProtocolDto(new BoardDto(1, 1, "N", "NO_ONE"), Map.of(), "IMP"));
        var file = Files.createTempFile(directory, "report-", ".html").toFile();
        when(results.getResults(author)).thenReturn(report);
        when(results.getProtocols(author)).thenReturn(protocols);
        when(creator.create(report)).thenReturn(file);
        when(creator.create(protocols)).thenReturn(file);
        when(client.execute(any(SendDocument.class))).thenAnswer(invocation -> {
            var document = (SendDocument) invocation.getArgument(0);
            assertEquals("100", document.getChatId());
            assertTrue(file.isFile(), "Temporary file must exist until Telegram receives it");
            if (failDelivery) {
                throw new TelegramApiException("Delivery failed");
            }
            return null;
        });
        CommandHandler handler = command.equals("tournamentresults")
                ? new GetTournamentResultsHandler(results, creator) : new GetTournamentProtocolsHandler(results, creator);
        if (failDelivery) {
            assertThrows(TelegramApiException.class, () -> handler.handle(message("/" + command), client, author));
        } else {
            assertTrue(handler.handle(message("/" + command), client, author).isEmpty());
        }
        assertFalse(file.exists());
        if (command.equals("tournamentresults")) {
            verify(results).getResults(author);
            verify(creator).create(report);
            verify(client).execute(any(SendMessage.class));
        } else {
            verify(results).getProtocols(author);
            verify(creator).create(protocols);
        }
        verifyNoMoreInteractions(results, creator);
    }

    @Test
    void emptyTournamentProtocolsExplainAbsenceWithoutCreatingOrSendingFile() throws Exception {
        when(results.getProtocols(author)).thenReturn(List.of());
        assertTrue(new GetTournamentProtocolsHandler(results, creator).handle(message("/tournamentprotocols"), client, author).isEmpty());
        verifyNoInteractions(creator);
        verify(client, never()).execute(any(SendDocument.class));
        verify(client).execute(argThat((SendMessage sent) -> sent.getText().contains("пока нет сдач")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"preliminaryresults", "finishtournament"})
    void lifecycleCommandsResolveAuthorsInternalUuidAndPassItAsDirector(String command) throws Exception {
        var identities = mock(UserIdentityService.class);
        when(identities.resolve(any(), isNull())).thenReturn(Optional.of(author));
        CommandHandler handler = command.equals("preliminaryresults")
                ? new SetPreliminaryResultsStatusHandler(tournaments) : new FinishTournamentHandler(tournaments);
        var dispatcher = new MainCommandHandler(List.of(handler), identities);
        assertTrue(dispatcher.handle(message("/" + command), client, command).isEmpty());
        if (command.equals("preliminaryresults")) {
            verify(tournaments).setPreliminaryResultsStatus(author);
        } else {
            verify(tournaments).finishTournament(author);
        }
        verifyNoMoreInteractions(tournaments);
        verify(client).execute(any(SendMessage.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"preliminaryresults", "finishtournament", "tournamentresults", "tournamentprotocols"})
    void rejectedDomainOperationDoesNotSendSuccessOrCreateFile(String command) {
        var denied = new DomainValidationException("Недопустимое состояние");
        doThrow(denied).when(tournaments).setPreliminaryResultsStatus(author);
        doThrow(denied).when(tournaments).finishTournament(author);
        when(results.getResults(author)).thenThrow(denied);
        when(results.getProtocols(author)).thenThrow(denied);
        CommandHandler handler = switch (command) {
            case "preliminaryresults" -> new SetPreliminaryResultsStatusHandler(tournaments);
            case "finishtournament" -> new FinishTournamentHandler(tournaments);
            case "tournamentresults" -> new GetTournamentResultsHandler(results, creator);
            default -> new GetTournamentProtocolsHandler(results, creator);
        };
        assertSame(denied, assertThrows(DomainValidationException.class, () -> handler.handle(message("/" + command), client, author)));
        verifyNoInteractions(client, creator);
    }
}
