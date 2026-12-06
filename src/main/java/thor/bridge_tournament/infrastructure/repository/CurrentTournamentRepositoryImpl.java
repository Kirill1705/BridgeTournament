package thor.bridge_tournament.infrastructure.repository;

import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import thor.bridge_tournament.core.port.output.repository.CurrentTournamentRepository;
import thor.bridge_tournament.core.port.output.TransactionalManager;
import thor.bridge_tournament.infrastructure.jpa.CurrentTournamentEntity;
import thor.bridge_tournament.infrastructure.jpa.repository.CurrentTournamentJpaRepository;

import java.util.Optional;
import java.util.UUID;
import java.util.List;
import java.util.Objects;

@Repository
@AllArgsConstructor
@Slf4j
public class CurrentTournamentRepositoryImpl implements CurrentTournamentRepository {
    private final CurrentTournamentJpaRepository repository;
    private final TransactionalManager transactions;
    
    @Override
    public Optional<UUID> getTournamentIdByTd(UUID tdId) {
        return repository.findById(tdId).map(CurrentTournamentEntity::getTdId);
    }

    @Override
    public Optional<UUID> getTournamentIdByPlayer(UUID playerId) {
        return repository.findById(playerId).map(CurrentTournamentEntity::getPlayerId);
    }

    @Override
    @Transactional
    public void lockSelection(UUID userId) {
        repository.lockSelection(userId);
    }

    @Override
    @Transactional
    public void switchTd(UUID tournamentId, UUID tdId) {
        CurrentTournamentEntity current = repository.findById(tdId)
                .orElseGet(() -> new CurrentTournamentEntity(tdId, null, null));
        UUID previous = current.getTdId();
        current.setTdId(tournamentId);
        repository.save(current);
        logChange(tdId, "director", previous, tournamentId);
    }

    @Override
    @Transactional
    public void switchPlayer(UUID tournamentId, UUID playerId) {
        CurrentTournamentEntity current = repository.findById(playerId)
                .orElseGet(() -> new CurrentTournamentEntity(playerId, null, null));
        UUID previous = current.getPlayerId();
        current.setPlayerId(tournamentId);
        repository.save(current);
        logChange(playerId, "player", previous, tournamentId);
    }

    @Override
    @Transactional
    public void clearPlayers(UUID tournamentId, List<UUID> playerIds) {
        repository.clearPlayers(tournamentId, playerIds);
        transactions.afterCommit(() -> log.info("current_tournament_players_cleared tournament_id={} user_ids={}", tournamentId, playerIds));
    }

    @Override
    @Transactional
    public boolean clearPlayer(UUID tournamentId, UUID playerId) {
        if (repository.clearPlayers(tournamentId, List.of(playerId)) == 0) return false;
        logChange(playerId, "player", tournamentId, null);
        return true;
    }

    @Override
    @Transactional
    public boolean clearTd(UUID tournamentId, UUID tdId) {
        if (repository.clearTd(tournamentId, tdId) == 0) return false;
        logChange(tdId, "director", tournamentId, null);
        return true;
    }

    private void logChange(UUID userId, String role, UUID previous, UUID current) {
        if (!Objects.equals(previous, current)) {
            transactions.afterCommit(() -> log.info("current_tournament_changed user_id={} role={} from={} to={}",
                    userId, role, previous, current));
        }
    }
}
