package thor.bridge_tournament.infrastructure.repository;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import thor.bridge_tournament.core.port.output.repository.CurrentTournamentRepository;
import thor.bridge_tournament.core.port.output.TransactionalManager;
import thor.bridge_tournament.core.service.access.OperationLogContext;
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
    private final EntityManager entityManager;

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
        CurrentTournamentEntity current = lockedSelection(tdId);
        UUID previous = current.getTdId();
        current.setTdId(tournamentId);
        logChange(tdId, "director", previous, tournamentId);
        UUID player = current.getPlayerId();
        if (conflicts(player, tournamentId)) {
            current.setPlayerId(null);
            logChange(tdId, "player", player, null);
        }
    }

    @Override
    @Transactional
    public void switchPlayer(UUID tournamentId, UUID playerId) {
        CurrentTournamentEntity current = lockedSelection(playerId);
        UUID previous = current.getPlayerId();
        current.setPlayerId(tournamentId);
        logChange(playerId, "player", previous, tournamentId);
        UUID director = current.getTdId();
        if (conflicts(director, tournamentId)) {
            current.setTdId(null);
            logChange(playerId, "director", director, null);
        }
    }

    private CurrentTournamentEntity lockedSelection(UUID userId) {
        repository.ensureSelection(userId);
        CurrentTournamentEntity current = entityManager.getReference(CurrentTournamentEntity.class, userId);
        entityManager.refresh(current, LockModeType.PESSIMISTIC_WRITE);
        return current;
    }

    private static boolean conflicts(UUID otherTournament, UUID tournamentId) {
        return tournamentId != null && otherTournament != null && !otherTournament.equals(tournamentId);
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
            String operationId = MDC.get(OperationLogContext.ID);
            transactions.afterCommit(() -> log.info("current_tournament_changed user_id={} role={} from={} to={} operation_id={}",
                    userId, role, previous, current, operationId));
        }
    }
}
