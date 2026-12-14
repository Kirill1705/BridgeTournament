package thor.bridge_tournament.infrastructure.jpa.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.Lock;
import jakarta.persistence.LockModeType;
import org.springframework.transaction.annotation.Transactional;
import thor.bridge_tournament.infrastructure.jpa.CurrentTournamentEntity;

import java.util.UUID;
import java.util.List;
import java.util.Optional;

public interface CurrentTournamentJpaRepository extends JpaRepository<CurrentTournamentEntity, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT ct FROM CurrentTournamentEntity ct WHERE ct.id = :userId")
    Optional<CurrentTournamentEntity> lockSelection(UUID userId);

    @Modifying(flushAutomatically = true)
    @Query(value = "INSERT INTO users_current (user_id) VALUES (:userId) ON CONFLICT (user_id) DO NOTHING", nativeQuery = true)
    void ensureSelection(UUID userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query("UPDATE CurrentTournamentEntity ct SET ct.playerId = null WHERE ct.playerId = :tournamentId AND ct.id IN (:playerIds)")
    int clearPlayers(UUID tournamentId, List<UUID> playerIds);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query("UPDATE CurrentTournamentEntity ct SET ct.tdId = null WHERE ct.tdId = :tournamentId AND ct.id = :tdId")
    int clearTd(UUID tournamentId, UUID tdId);
}
