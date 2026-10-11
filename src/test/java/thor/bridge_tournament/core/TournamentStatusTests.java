package thor.bridge_tournament.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import thor.bridge_tournament.core.domain.tournament.CountType;
import thor.bridge_tournament.core.domain.tournament.Tournament;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.exception.DomainValidationException;

import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class TournamentStatusTests {
    private final UUID director = UUID.randomUUID();
    private final UUID player = UUID.randomUUID();

    @Test
    void defaultTournamentHasNoMovementAndAllowsAbsentCounts() {
        var tournament = new Tournament(director, null, null, CountType.MP, "Свободная игра");
        assertFalse(tournament.isWithMovement());
        assertNull(tournament.getBoards());
        assertNull(tournament.getRounds());
        assertThrows(DomainValidationException.class, tournament::getPossibleRoundsQuantity);
        assertThrows(DomainValidationException.class, () -> tournament.generateBoards(Set.of()));
        assertThrows(DomainValidationException.class, () -> new Tournament(director, null, null, CountType.MP, "Moving", true));
    }

    @ParameterizedTest
    @EnumSource(TournamentStatus.class)
    void additionalPlayersAreAllowedOnlyBeforeStartOrDuringNonMovingPlay(TournamentStatus status) {
        var moving = tournament(status);
        var nonMoving = new Tournament(director, null, null, "Свободная игра", UUID.randomUUID(), Set.of(director), CountType.MP, status, false);
        if (status == TournamentStatus.CREATED) {
            assertDoesNotThrow(moving::checkPlayersCanBeAdded);
            assertDoesNotThrow(nonMoving::checkPlayersCanBeAdded);
        } else if (status == TournamentStatus.STARTED) {
            assertThrows(DomainValidationException.class, moving::checkPlayersCanBeAdded);
            assertDoesNotThrow(nonMoving::checkPlayersCanBeAdded);
        } else {
            assertThrows(DomainValidationException.class, moving::checkPlayersCanBeAdded);
            assertThrows(DomainValidationException.class, nonMoving::checkPlayersCanBeAdded);
        }
    }

    @Test
    void newTournamentBelongsToCreatorAndFollowsAllStages() {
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
    void repeatedSkippedAndBackwardTransitionsDoNotChangeState(TournamentStatus from, TournamentStatus target) {
        var tournament = tournament(from);
        assertThrows(DomainValidationException.class, () -> {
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
    void resultsAreAlwaysAvailableToDirectorAndOnlyPublishedResultsToPlayer(TournamentStatus status) {
        var tournament = tournament(status);
        assertDoesNotThrow(() -> tournament.checkResultsAvailable(director));
        if (status == TournamentStatus.CREATED || status == TournamentStatus.STARTED) {
            assertThrows(DomainValidationException.class, () -> tournament.checkResultsAvailable(player));
        } else {
            assertDoesNotThrow(() -> tournament.checkResultsAvailable(player));
        }
    }

    @ParameterizedTest
    @EnumSource(TournamentStatus.class)
    void entryIsAllowedOnlyWhileTournamentIsOpen(TournamentStatus status) {
        var tournament = tournament(status);
        if (status == TournamentStatus.STARTED || status == TournamentStatus.PRELIMINARY_RESULTS) {
            assertDoesNotThrow(tournament::checkEntryAllowed);
        } else {
            assertThrows(DomainValidationException.class, tournament::checkEntryAllowed);
        }
    }

    @ParameterizedTest
    @EnumSource(value = TournamentStatus.class, names = {"STARTED", "PRELIMINARY_RESULTS", "FINISHED"})
    void directorCannotBeAddedAfterStart(TournamentStatus status) {
        var tournament = tournament(status);
        assertThrows(DomainValidationException.class, () -> tournament.addTd(player));
        assertEquals(Set.of(director), tournament.getTds());
    }

    private Tournament tournament(TournamentStatus status) {
        return new Tournament(director, 8, 4, "Club", UUID.randomUUID(), Set.of(director), CountType.MP, status, true);
    }
}
