package thor.infrastructure;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import thor.bridge_tournament.core.domain.CurrentTournamentManager;
import thor.bridge_tournament.core.domain.board.PairSide;
import thor.bridge_tournament.core.domain.movement.MovementBodyNode;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.domain.tournament.Tournament;
import thor.bridge_tournament.core.domain.settings.SettingKey;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.exception.ResourceNotFoundException;
import thor.bridge_tournament.core.exception.TournamentAccessException;
import thor.bridge_tournament.core.exception.TournamentParticipationException;
import thor.bridge_tournament.core.exception.TournamentStateException;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.board.RawBoardEntry;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.board.PairBoardResult;
import thor.bridge_tournament.core.port.dto.movement.MovementDto;
import thor.bridge_tournament.core.port.dto.movement.PairMovementEntryDto;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.input.*;
import thor.bridge_tournament.core.port.output.repository.BoardEntryRepository;
import thor.bridge_tournament.core.port.output.repository.CurrentTournamentRepository;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@InfrastructureTest
public class TournamentPlayerReplacementTests {
    @Autowired private TournamentService tournaments;
    @Autowired private UserService users;
    @Autowired private MovementService movements;
    @Autowired private TournamentBoardEntryService entries;
    @Autowired private TournamentResultService results;
    @Autowired private BoardEntryEditService edits;
    @Autowired private CurrentTournamentManager current;
    @Autowired private CurrentTournamentRepository currentRepository;
    @Autowired private BoardEntryRepository records;
    @Autowired private UserSettingsService settings;

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void pairedReplacementInheritsResultsAndScheduleAndRevokesOldPlayersEditing(boolean moving) {
        UUID td = user();
        UUID original = user();
        UUID partner = user();
        UUID opponent = user();
        UUID replacement = user();
        tournaments.createTournament(td, moving ? 2 : null, "IMP", "Замена", moving ? 1 : null, moving);
        Tournament tournament = current.getByTd(td);
        tournaments.addPair(td, original, partner);
        tournaments.addPair(td, opponent, user());
        PairDto pair = tournaments.getAllPlayers(td).pairs().stream()
                .filter(candidate -> candidate.firstPlayer().id().equals(original)).findFirst().orElseThrow();
        if (moving) movements.addMovement(new MovementDto("howell", 1, 2, List.of(new MovementBodyNode(1, 2, 1, 1, 0))));
        tournaments.startTournament(td);
        var raw = new RawBoardEntry("4S", "N", "cK", 0);
        PairBoardResult saved = entries.addTournamentBoardEntryForPlayer(original, 1, raw, moving ? null : opponent, moving ? null : PairSide.NS);
        List<PairMovementEntryDto> card = moving ? movements.getMovementCard(original) : List.of();
        tournaments.setPreliminaryResultsStatus(td);
        tournaments.changePlayer(td, original, replacement);
        assertTrue(currentRepository.getTournamentIdByPlayer(original).isEmpty());
        assertEquals(tournament.getUuid(), current.getByPlayerId(replacement).getUuid());
        PairDto updated = tournaments.getAllPlayers(td).pairs().stream().filter(candidate -> candidate.id().equals(pair.id())).findFirst().orElseThrow();
        assertEquals(replacement, updated.firstPlayer().id());
        assertEquals(partner, updated.secondPlayer().id());
        BoardEntryDto record = records.findByIdForUpdate(saved.entryId()).orElseThrow();
        assertEquals(original, record.writer().id(), "Approved entries keep the original author");
        assertEquals(saved.entryId(), record.id());
        assertEquals(saved.revision(), record.revision());
        assertEquals(saved.entry().contract(), record.contract());
        assertEquals(saved.entry().ns().id(), record.ns().id());
        assertEquals(saved.entry().ew().id(), record.ew().id());
        assertTrue(List.of(record.ns().firstPlayer().id(), record.ns().secondPlayer().id(), record.ew().firstPlayer().id(), record.ew().secondPlayer().id()).contains(replacement));
        assertThrows(TournamentParticipationException.class, () -> edits.getLastEntry(original));
        if (moving) {
            List<PairMovementEntryDto> inherited = movements.getMovementCard(replacement);
            assertEquals(card.size(), inherited.size());
            assertEquals(card.getFirst().round(), inherited.getFirst().round());
        }
        BoardEntryDto protocolEntry = results.getProtocols(td).getFirst().protocol().keySet().iterator().next();
        assertEquals(replacement, protocolEntry.ns().id().equals(pair.id())
                ? protocolEntry.ns().firstPlayer().id() : protocolEntry.ew().firstPlayer().id());
    }

    @ParameterizedTest
    @EnumSource(TournamentStatus.class)
    public void unpairedReplacementIsAllowedUntilFinishedAndPreservesDirectorRole(TournamentStatus status) {
        UUID td = user();
        UUID replacement = user();
        tournaments.createTournament(td, null, "MP", "Замена", null, false);
        UUID tournamentId = current.getByTd(td).getUuid();
        tournaments.addPlayer(td, td);
        if (status != TournamentStatus.CREATED) tournaments.startTournament(td);
        if (status == TournamentStatus.PRELIMINARY_RESULTS || status == TournamentStatus.FINISHED) tournaments.setPreliminaryResultsStatus(td);
        if (status == TournamentStatus.FINISHED) {
            tournaments.finishTournament(td);
            assertThrows(TournamentStateException.class, () -> tournaments.changePlayer(td, td, replacement));
            assertEquals(td, tournaments.getAllPlayers(td).playersWithOutPair().getFirst().id());
        } else {
            tournaments.changePlayer(td, td, replacement);
            assertEquals(replacement, tournaments.getAllPlayers(td).playersWithOutPair().getFirst().id());
            assertTrue(currentRepository.getTournamentIdByPlayer(td).isEmpty());
            assertEquals(tournamentId, current.getByPlayerId(replacement).getUuid());
        }
        assertEquals(tournamentId, current.getByTd(td).getUuid());
    }

    @Test
    public void rejectsNonParticipantsExistingParticipantsUnknownUsersAndNonDirectors() {
        UUID td = user();
        UUID player = user();
        UUID partner = user();
        UUID outsider = user();
        tournaments.createTournament(td, null, "MP", "Проверки", null, false);
        tournaments.addPair(td, player, partner);
        tournaments.addPlayer(td, outsider);
        assertThrows(DomainValidationException.class, () -> tournaments.changePlayer(td, player, player));
        assertThrows(TournamentParticipationException.class, () -> tournaments.changePlayer(td, player, partner));
        assertThrows(TournamentParticipationException.class, () -> tournaments.changePlayer(td, player, outsider));
        assertThrows(TournamentParticipationException.class, () -> tournaments.changePlayer(td, td, user()));
        assertThrows(ResourceNotFoundException.class, () -> tournaments.changePlayer(td, player, UUID.randomUUID()));
        currentRepository.switchTd(current.getByTd(td).getUuid(), outsider);
        assertThrows(TournamentAccessException.class, () -> tournaments.changePlayer(outsider, player, user()));
        assertEquals(player, tournaments.getAllPlayers(td).pairs().getFirst().firstPlayer().id());
    }

    @Test
    public void replacementChangesOnlyThisTournamentAndDoesNotClearAnotherCurrentTournament() {
        UUID firstTd = user();
        UUID secondTd = user();
        UUID original = user();
        UUID partner = user();
        UUID replacement = user();
        UUID opponent = user();
        var drafts = new java.util.ArrayList<UUID>();
        settings.setSetting(opponent, SettingKey.REQUEST_RESULT_CONFIRMATION.name(), "true");
        for (UUID td : List.of(firstTd, secondTd)) {
            tournaments.createTournament(td, null, "MP", "Турнир", null, false);
            tournaments.addPair(td, original, partner);
            tournaments.addPair(td, opponent, user());
            tournaments.startTournament(td);
            drafts.add(entries.addTournamentBoardEntryForPlayer(original, 1,
                    new RawBoardEntry("4S", "N", "cK", 0), opponent, PairSide.NS).entryId());
        }
        UUID secondTournament = current.getByTd(secondTd).getUuid();
        tournaments.changePlayer(firstTd, original, replacement);
        assertTrue(tournaments.getAllPlayers(firstTd).pairs().stream().anyMatch(pair -> pair.firstPlayer().id().equals(replacement)));
        assertTrue(tournaments.getAllPlayers(secondTd).pairs().stream().anyMatch(pair -> pair.firstPlayer().id().equals(original)));
        assertEquals(secondTournament, current.getByPlayerId(original).getUuid());
        assertEquals(replacement, records.findByIdForUpdate(drafts.getFirst()).orElseThrow().writer().id());
        assertEquals(original, records.findByIdForUpdate(drafts.getLast()).orElseThrow().writer().id());
    }

    private UUID user() {
        return users.register(new UserDto(null, null, "Имя", "Фамилия", 5d));
    }
}
