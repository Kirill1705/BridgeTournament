package thor.bridge_tournament.core.port.input;

import thor.bridge_tournament.core.port.dto.tournament.TeamTournamentStartDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentStartOptionsDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentPlayers;
import thor.bridge_tournament.core.port.dto.tournament.TournamentEntryContextDto;
import thor.bridge_tournament.core.port.dto.tournament.CurrentTournamentsDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentSummaryDto;
import thor.bridge_tournament.core.port.dto.UserDto;

import java.util.List;
import java.util.UUID;

public interface TournamentService {
    void createTournament(UUID ownerId, Integer boards, String countType, String name, Integer rounds, boolean withMovement);

    void addTournamentDirector(UUID ownerId, UUID tdId);

    void addPlayer(UUID ownerId, UUID playerId);

    void addPair(UUID ownerId, UUID initiatorId, UUID partnerId);

    /** All tournaments created in the last hour, newest first. */
    List<TournamentSummaryDto> getRecentTournaments();

    TournamentPlayers getRegistrationPlayers(UUID tournamentId);

    /** Registers the command author in the selected tournament; null partnerId means without a partner. */
    void joinTournament(UUID tournamentId, UUID playerId, UUID partnerId);

    /** Atomically creates a partner restricted to this tournament and registers the pair. */
    UUID registerPartnerAndJoin(UUID tournamentId, UUID playerId, UserDto partner);

    List<UserDto> removePlayer(UUID tdId, UUID playerId);

    /** Leaves the player's current tournament together with their partner, preserving recorded results. */
    List<UserDto> leaveTournament(UUID playerId);

    /** Replaces a participant in the director's current tournament, preserving pairs and results; unavailable in FINISHED. */
    void changePlayer(UUID tdId, UUID playerId, UUID replacementId);

    List<UserDto> getTds(UUID tdId);

    TournamentPlayers getAllPlayers(UUID tdId);

    CurrentTournamentsDto getCurrentTournaments(UUID userId);

    TournamentEntryContextDto getBoardEntryContext(UUID playerId);

    TournamentEntryContextDto getOutsideMovementEntryContext(UUID playerId);

    void startTournament(UUID ownerId);

    TournamentStartOptionsDto getStartOptions(UUID directorId);

    void startTournament(UUID directorId, UUID tournamentId);

    TeamTournamentStartDto startTeamTournament(UUID directorId, UUID tournamentId);

    void cancelTournamentStart(UUID directorId);

    void addBoardToTournament(int boardId, UUID tdId);

    void setPreliminaryResultsStatus(UUID tdId);

    void finishTournament(UUID tdId);
}
