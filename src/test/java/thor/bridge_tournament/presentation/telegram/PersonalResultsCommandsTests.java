package thor.bridge_tournament.presentation.telegram;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.telegram.telegrambots.meta.api.methods.send.SendDocument;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentPlayers;
import thor.bridge_tournament.core.port.dto.tournament_result.PersonalTournamentResultsDto;
import thor.bridge_tournament.core.port.input.TournamentResultService;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.presentation.html.HtmlProtocolCreator;
import thor.bridge_tournament.presentation.telegram.handler.GetPersonalResultsHandler;
import thor.bridge_tournament.presentation.telegram.handler.GetPersonalResultsByTdHandler;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static thor.bridge_tournament.presentation.telegram.TournamentCommandsTests.*;

class PersonalResultsCommandsTests {
    private final UserDto td = new UserDto(UUID.randomUUID(), null, "Иван", "Иванов", 5d);
    private final UserDto player = new UserDto(UUID.randomUUID(), "player", "Анна", "Смирнова", 5d);
    private final TournamentResultService results = mock(TournamentResultService.class);
    private final TournamentService tournaments = mock(TournamentService.class);
    private final PersonalResultsMessages messages = mock(PersonalResultsMessages.class);
    private final TelegramClient client = mock(TelegramClient.class);
    private final PersonalTournamentResultsDto report = new PersonalTournamentResultsDto(null, null, List.of(), null);
    @TempDir Path directory;

    @Test
    void playerCommandUsesOnlyItsAuthorsInternalUuidAndPropagatesDenial() throws Exception {
        when(results.getPersonalResults(player.id())).thenReturn(report);
        var handler = new GetPersonalResultsHandler(results, messages);
        assertTrue(handler.handle(message("/personalresults"), client, player.id()).isEmpty());
        verify(results).getPersonalResults(player.id());
        verify(messages).send(client, 100L, report);
        when(results.getPersonalResults(td.id())).thenThrow(new DomainValidationException("Недоступно"));
        assertThrows(DomainValidationException.class, () -> handler.handle(message("/personalresults"), client, td.id()));
        verifyNoMoreInteractions(messages);
    }

    @ParameterizedTest
    @ValueSource(strings = {"button", "surname", "username", "partner_username"})
    void directorSelectsPairByButtonsOrEitherPlayersSurnameOrUsernameWithoutReloadingTheList(String input) throws Exception {
        var partner = new UserDto(UUID.randomUUID(), "partner", "Пётр", "Иванов", 5d);
        var pair = new PairDto(UUID.randomUUID(), partner, player);
        when(tournaments.getTds(td.id())).thenReturn(List.of(td));
        when(tournaments.getAllPlayers(td.id())).thenReturn(new TournamentPlayers(List.of(td), List.of(pair)));
        when(results.getPersonalResultsByTd(td.id(), partner.id())).thenReturn(report);
        var session = new GetPersonalResultsByTdHandler(results, tournaments, messages)
                .handle(message("/personalresultsbytd"), client, td.id()).orElseThrow();
        assertTrue(selectionButtons(client).stream().noneMatch(button -> button.getCallbackData().contains(":user:")));
        assertTrue(selectionButtons(client).stream().anyMatch(button -> button.getText().contains("Иванов П. — Смирнова А.")));
        String choice = selectionButton(client, ":pair:" + pair.id());
        assertFalse(session.handleMessage(callback(choice.replace(pair.id().toString(), UUID.randomUUID().toString())), client));
        if (input.equals("surname")) {
            assertFalse(session.handleMessage(message("Смирнова"), client));
            choice = selectionButton(client, ":pair:" + pair.id());
        }
        var selected = input.equals("username") ? message("@player") : input.equals("partner_username") ? message("@partner") : callback(choice);
        assertTrue(session.handleMessage(selected, client));
        assertTrue(session.handleMessage(message("duplicate"), client));
        verify(results).getPersonalResultsByTd(td.id(), partner.id());
        verifyNoMoreInteractions(results);
        verify(messages).send(client, 100L, report);
        verify(tournaments).getAllPlayers(td.id());
    }

    @Test
    void nonDirectorCannotOpenPlayerSelection() {
        when(tournaments.getTds(player.id())).thenReturn(List.of(td));
        assertThrows(DomainValidationException.class, () -> new GetPersonalResultsByTdHandler(results, tournaments, messages)
                .handle(message("/personalresultsbytd"), client, player.id()));
        verify(tournaments, never()).getAllPlayers(any());
        verifyNoInteractions(results, messages, client);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void sharedDocumentDeliveryDeletesTheTemporaryHtmlOnSuccessAndFailure(boolean fail) throws Exception {
        var creator = mock(HtmlProtocolCreator.class);
        var file = Files.createTempFile(directory, "personal-", ".html").toFile();
        when(creator.create(report)).thenReturn(file);
        if (fail) when(client.execute(any(SendDocument.class))).thenThrow(new TelegramApiException("Delivery failed"));
        var sender = new PersonalResultsMessages(creator);
        if (fail) assertThrows(TelegramApiException.class, () -> sender.send(client, 100L, report));
        else sender.send(client, 100L, report);
        assertFalse(file.exists());
    }
}
