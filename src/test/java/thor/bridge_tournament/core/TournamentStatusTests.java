package thor.bridge_tournament.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import thor.bridge_tournament.core.domain.tournament.CountType;
import thor.bridge_tournament.core.domain.tournament.Tournament;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.exception.TournamentAccessException;
import thor.bridge_tournament.core.exception.TournamentModeException;
import thor.bridge_tournament.core.exception.TournamentStateException;

import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

public class TournamentStatusTests {
    private final UUID director = UUID.randomUUID();
    private final UUID player = UUID.randomUUID();

    @Test
    public void defaultTournamentHasNoMovementAndAllowsAbsentCounts() {
        var tournament = new Tournament(director, null, null, CountType.MP, "Свободная игра");
        assertFalse(tournament.isWithMovement());
        assertNull(tournament.getBoards());
        assertNull(tournament.getRounds());
        assertThrows(TournamentModeException.class, tournament::getPossibleRoundsQuantity);
        assertThrows(TournamentModeException.class, () -> tournament.generateBoards(Set.of()));
        assertThrows(DomainValidationException.class, () -> new Tournament(director, null, null, CountType.MP, "Moving", true));
    }

    @Test
    public void newTournamentBelongsToCreatorAndFollowsAllStages() {
        var tournament = new Tournament(director, 8, 4, CountType.MP, "Club", true);
        assertEquals(TournamentStatus.CREATED, tournament.getStatus());
        assertDoesNotThrow(() -> tournament.checkDirector(director));
        tournament.start();
        assertEquals(TournamentStatus.STARTED, tournament.getStatus());
        tournament.setPreliminaryResultsStatus();
        assertEquals(TournamentStatus.PRELIMINARY_RESULTS, tournament.getStatus());
        tournament.finish();
        assertEquals(TournamentStatus.FINISHED, tournament.getStatus());
    }

    @ParameterizedTest
    @CsvSource({
            "CREATED, PRELIMINARY_RESULTS", "CREATED, FINISHED",
            "STARTED, STARTED", "STARTED, FINISHED",
            "PRELIMINARY_RESULTS, STARTED", "PRELIMINARY_RESULTS, PRELIMINARY_RESULTS",
            "FINISHED, STARTED", "FINISHED, PRELIMINARY_RESULTS", "FINISHED, FINISHED"
    })
    public void repeatedSkippedAndBackwardTransitionsDoNotChangeState(TournamentStatus from, TournamentStatus target) {
        Tournament tournament = tournament(from);
        assertThrows(TournamentStateException.class, () -> {
            switch (target) {
                case STARTED -> tournament.start();
                case PRELIMINARY_RESULTS -> tournament.setPreliminaryResultsStatus();
                case FINISHED -> tournament.finish();
                default -> fail("No command transitions back to CREATED");
            }
        });
        assertEquals(from, tournament.getStatus());
    }

    @ParameterizedTest
    @EnumSource(TournamentStatus.class)
    public void resultsAreAlwaysAvailableToDirectorAndOnlyPublishedResultsToPlayer(TournamentStatus status) {
        Tournament tournament = tournament(status);
        assertDoesNotThrow(() -> tournament.checkResultsAvailable(director));
        if (status == TournamentStatus.CREATED || status == TournamentStatus.STARTED) {
            assertThrows(TournamentAccessException.class, () -> tournament.checkResultsAvailable(player));
        } else {
            assertDoesNotThrow(() -> tournament.checkResultsAvailable(player));
        }
    }

    @ParameterizedTest
    @EnumSource(TournamentStatus.class)
    public void entryIsAllowedOnlyWhileTournamentIsOpen(TournamentStatus status) {
        Tournament tournament = tournament(status);
        if (status == TournamentStatus.STARTED || status == TournamentStatus.PRELIMINARY_RESULTS) {
            assertDoesNotThrow(tournament::checkEntryAllowed);
        } else {
            assertThrows(TournamentStateException.class, tournament::checkEntryAllowed);
        }
        if (status == TournamentStatus.PRELIMINARY_RESULTS || status == TournamentStatus.FINISHED) assertDoesNotThrow(tournament::checkPersonalResultsAvailable);
        else assertThrows(TournamentAccessException.class, tournament::checkPersonalResultsAvailable);
    }

    @ParameterizedTest
    @CsvSource({"CREATED,false,true", "CREATED,true,true", "STARTED,false,true", "STARTED,true,false",
            "PRELIMINARY_RESULTS,false,false", "PRELIMINARY_RESULTS,true,false", "FINISHED,false,false", "FINISHED,true,false"})
    public void directorEditingAndSelfRegistrationHaveSeparateRestrictions(TournamentStatus status, boolean moving, boolean canJoin) {
        var tournament = new Tournament(director, 8, 4, "Club", UUID.randomUUID(), new java.util.HashSet<>(Set.of(director)), CountType.MP, status, moving);
        if (canJoin) assertDoesNotThrow(tournament::checkPlayersCanBeAdded);
        else assertThrows(TournamentStateException.class, tournament::checkPlayersCanBeAdded);
        if (status == TournamentStatus.FINISHED) {
            assertThrows(TournamentStateException.class, tournament::checkParticipantsCanBeChanged);
            assertThrows(TournamentStateException.class, () -> tournament.addTd(player));
        } else {
            assertDoesNotThrow(tournament::checkParticipantsCanBeChanged);
            assertDoesNotThrow(() -> tournament.addTd(player));
        }
    }

    @ParameterizedTest
    @CsvSource({"CREATED,false,true", "CREATED,true,true", "STARTED,false,true", "STARTED,true,false",
            "PRELIMINARY_RESULTS,false,true", "PRELIMINARY_RESULTS,true,false", "FINISHED,false,false", "FINISHED,true,false"})
    public void leavingDependsOnStatusAndMovement(TournamentStatus status, boolean moving, boolean allowed) {
        var tournament = new Tournament(director, 8, 4, "Club", UUID.randomUUID(), Set.of(director), CountType.MP, status, moving);
        if (allowed) assertDoesNotThrow(tournament::checkPlayerCanLeave);
        else assertThrows(TournamentStateException.class, tournament::checkPlayerCanLeave);
    }

    private Tournament tournament(TournamentStatus status) {
        return new Tournament(director, 8, 4, "Club", UUID.randomUUID(), Set.of(director), CountType.MP, status, true);
    }

    @ParameterizedTest
    @CsvSource({"CREATED,false,false", "STARTED,false,false", "PRELIMINARY_RESULTS,false,false", "FINISHED,false,false",
            "CREATED,true,false", "STARTED,true,true", "PRELIMINARY_RESULTS,true,true", "FINISHED,true,false"})
    public void withdrawalIsLimitedToStartedOrPreliminaryMovingTournaments(TournamentStatus status, boolean moving, boolean allowed) {
        var tournament = new Tournament(director, 4, 2, "Турнир", UUID.randomUUID(), Set.of(director), CountType.MP, status, moving);
        if (allowed) assertDoesNotThrow(tournament::checkBoardCanBeWithdrawn);
        else if (moving) assertThrows(TournamentStateException.class, tournament::checkBoardCanBeWithdrawn);
        else assertThrows(TournamentModeException.class, tournament::checkBoardCanBeWithdrawn);
    }
}
