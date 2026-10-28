package thor.bridge_tournament.core.port.output.repository;

import thor.bridge_tournament.core.port.dto.tournament.TournamentDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentSummaryDto;

import java.time.Instant;

import java.util.List;
import java.util.UUID;

public interface TournamentRepository {
    UUID save(TournamentDto tournamentDto);

    TournamentDto getById(UUID uuid);

    TournamentDto getByIdForUpdate(UUID uuid);

    List<TournamentSummaryDto> findCreatedBetween(Instant from, Instant to);

    void addPlayerWithoutPair(UUID playerId, UUID tournamentId);

    void addPair(UUID pair, UUID tournamentId);

    void removePair(UUID pair, UUID tournamentId);

    List<UUID> getPlayersWithoutPair(UUID tournamentId);

    List<UUID> getAllPairs(UUID tournamentId);

    List<UUID> getAllPlayerIds(UUID tournamentId);

    void removePlayersWithOutPairs(UUID tournamentId);

    void removePlayersWithoutPair(UUID tournamentId, List<UUID> playerIds);

    void changePlayer(UUID tournamentId, UUID playerId, UUID replacementId);
}
