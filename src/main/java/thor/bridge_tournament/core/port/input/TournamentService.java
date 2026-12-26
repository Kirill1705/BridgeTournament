package thor.bridge_tournament.core.port.input;

import thor.bridge_tournament.core.domain.movement.ScheduledBoard.Placement;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentPlayers;
import thor.bridge_tournament.core.port.dto.tournament.TournamentEntryContextDto;
import thor.bridge_tournament.core.port.dto.tournament.CurrentTournamentsDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentSummaryDto;
import thor.bridge_tournament.core.port.dto.UserDto;

import java.util.List;
import java.util.Set;
import java.util.UUID;

public interface TournamentService {
    UUID createWebTournament(UUID ownerId, String countType, String name);

    default void createTournament(UUID ownerId, String countType, String name) {
        createTournament(ownerId, null, countType, name, null, false);
    }

    void createTournament(UUID ownerId, Integer boards, String countType, String name, Integer rounds, boolean withMovement);

    void addTournamentDirector(UUID ownerId, UUID tdId);

    /** Grant access immediately and offer the director a change of their Telegram selection. */
    default void inviteTournamentDirector(UUID ownerId, UUID tdId) {
        inviteTournamentDirector(ownerId, tdId, null);
    }

    void inviteTournamentDirector(UUID ownerId, UUID tdId, UUID expectedTournamentId);

    void addPlayer(UUID ownerId, UUID playerId);

    record PairRegistrationResult(UUID pairId, boolean alreadyRegistered, int restoredBindings) {}

    /** Repeating a director registration for the same two players only restores their tournament selection. */
    PairRegistrationResult addPair(UUID ownerId, UUID initiatorId, UUID partnerId);

    /** Adds a pair atomically, creating a profile limited to the selected tournament for each player without an ID. */
    PairRegistrationResult addPairWithRegistration(UUID directorId, UUID tournamentId, UserDto first, UserDto second);

    /** All tournaments created in the last hour, newest first. */
    List<TournamentSummaryDto> getRecentTournaments();

    TournamentPlayers getRegistrationPlayers(UUID tournamentId);

    /** Registers the command author in the selected tournament; null partnerId means without a partner. */
    void joinTournament(UUID tournamentId, UUID playerId, UUID partnerId);

    /** Selects a tournament the player already belongs to. Returns false if it was already selected. */
    boolean restorePlayerBinding(UUID tournamentId, UUID playerId);

    /** Atomically creates a partner restricted to this tournament and registers the pair. */
    UUID registerPartnerAndJoin(UUID tournamentId, UUID playerId, UserDto partner);

    List<UserDto> removePlayer(UUID tdId, UUID playerId);

    PlayerRemoval previewPlayerRemoval(UUID tdId, UUID playerId);

    List<UserDto> removePlayer(UUID tdId, PlayerRemoval removal);

    record PlayerRemoval(UUID tournamentId, UUID playerId, PairDto pair, Set<Placement> unplayed) {}

    /** Leaves the player's current tournament together with their partner, preserving recorded results. */
    List<UserDto> leaveTournament(UUID playerId);

    boolean detachPlayer(UUID playerId, UUID tournamentId);

    boolean detachDirector(UUID directorId, UUID tournamentId);

    /** Replaces a participant in the director's current tournament, preserving pairs and results; unavailable in FINISHED. */
    void changePlayer(UUID tdId, UUID playerId, UUID replacementId);

    List<UserDto> getTds(UUID tdId);

    TournamentPlayers getAllPlayers(UUID tdId);

    TournamentPlayers getAllPlayers(UUID tdId, UUID tournamentId);

    CurrentTournamentsDto getCurrentTournaments(UUID userId);

    TournamentEntryContextDto getBoardEntryContext(UUID playerId);

    TournamentEntryContextDto getOutsideMovementEntryContext(UUID playerId);

    void startTournament(UUID ownerId);

    TournamentPlayers getStartOptions(UUID directorId);

    void startTournament(UUID directorId, UUID tournamentId);

    void cancelTournamentStart(UUID directorId);

    void addBoardToTournament(int boardId, UUID tdId);

    void setPreliminaryResultsStatus(UUID tdId);

    void finishTournament(UUID tdId);
}
