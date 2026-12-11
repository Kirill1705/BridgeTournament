package thor.bridge_tournament.infrastructure.repository;

import lombok.AllArgsConstructor;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import thor.bridge_tournament.core.exception.ResourceNotFoundException;
import thor.bridge_tournament.core.port.dto.tournament.TournamentDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentSummaryDto;

import java.time.Instant;
import thor.bridge_tournament.core.port.output.repository.TournamentRepository;
import thor.bridge_tournament.infrastructure.jpa.repository.TournamentJpaRepository;
import thor.bridge_tournament.infrastructure.jpa.TournamentEntity;
import thor.bridge_tournament.infrastructure.mapping.TournamentMapper;

import java.util.List;
import java.util.UUID;

@Repository
@AllArgsConstructor
public class TournamentRepositoryImpl implements TournamentRepository {
    private final TournamentJpaRepository repository;
    private final TournamentMapper mapper;
    private final EntityManager entityManager;

    @Override
    @Transactional
    public UUID save(TournamentDto tournamentDto) {
        if (tournamentDto.id() == null) {
            return repository.save(mapper.toJpa(tournamentDto)).getId();
        }
        TournamentEntity tournament = findTournament(tournamentDto.id());
        mapper.update(tournamentDto, tournament);
        return tournament.getId();
    }

    @Override
    public TournamentDto getById(UUID uuid) {
        return mapper.toDto(findTournament(uuid));
    }

    @Override
    public List<TournamentSummaryDto> findCreatedBetween(Instant from, Instant to) {
        return repository.findCreatedBetween(from, to);
    }

    @Override
    @Transactional
    public TournamentDto getByIdForUpdate(UUID uuid) {
        TournamentEntity tournament = findTournament(uuid);
        // Refresh must not discard state changes already made in this transaction, such as start().
        entityManager.flush();
        entityManager.refresh(tournament, LockModeType.PESSIMISTIC_WRITE);
        return mapper.toDto(tournament);
    }

    private TournamentEntity findTournament(UUID uuid) {
        return repository.findById(uuid).orElseThrow(() -> new ResourceNotFoundException("Турнир с указанным ID не найден."));
    }

    @Override
    @Transactional
    public void addPlayerWithoutPair(UUID playerId, UUID tournamentId) {
        repository.addPlayerToTournament(tournamentId, playerId);
    }

    @Override
    @Transactional
    public void addPair(UUID pair, UUID tournamentId) {
        repository.addPairToTournament(tournamentId, pair);
    }

    @Override
    @Transactional
    public void removePair(UUID pair, UUID tournamentId) {
        repository.removePairFromTournament(tournamentId, pair);
    }

    @Override
    public List<UUID> getPlayersWithoutPair(UUID tournamentId) {
        return repository.getAllPlayers(tournamentId);
    }

    @Override
    public List<UUID> getAllPairs(UUID tournamentId) {
        return repository.getAllPairs(tournamentId);
    }

    @Override
    public List<UUID> getAllPlayerIds(UUID tournamentId) {
        return repository.getAllPlayerIds(tournamentId);
    }

    @Override
    @Transactional
    public void removePlayersWithOutPairs(UUID tournamentId) {
        repository.removeAllPlayers(tournamentId);
    }

    @Override
    @Transactional
    public void removePlayersWithoutPair(UUID tournamentId, List<UUID> playerIds) {
        repository.removePlayers(tournamentId, playerIds);
    }

    @Override
    @Transactional
    public void changePlayer(UUID tournamentId, UUID playerId, UUID replacementId) {
        repository.changeDraftWriter(tournamentId, playerId, replacementId);
        repository.changePairPlayer(tournamentId, playerId, replacementId);
        repository.changeUnpairedPlayer(tournamentId, playerId, replacementId);
    }
}
