package thor.bridge_tournament.infrastructure.jpa.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import thor.bridge_tournament.infrastructure.jpa.UserEntity;

import java.util.UUID;
import java.util.List;

public interface UserJpaRepository extends JpaRepository<UserEntity, UUID> {
    @Query(value = """
            SELECT u.* FROM users u WHERE u.removed = false AND u.id IN (
                SELECT ea.user_id FROM external_accounts ea WHERE ea.provider = :provider
                    AND lower(ltrim(btrim(ea.username), '@')) = lower(ltrim(btrim(:username), '@'))
                UNION
                SELECT pending.user_id FROM pending_external_accounts pending WHERE pending.provider = :provider
                    AND pending.username = lower(ltrim(btrim(:username), '@'))
            )
            """, nativeQuery = true)
    List<UserEntity> findByProviderAndUsername(String provider, String username);

    @Query("SELECT u FROM UserEntity u WHERE lower(trim(u.surname)) = lower(trim(:surname))")
    List<UserEntity> findBySurname(String surname);

    @Query(value = """
            SELECT u.* FROM users u
            WHERE u.registration_provider = :provider
                AND lower(ltrim(btrim(u.username), '@')) = lower(ltrim(btrim(:username), '@'))
            FOR UPDATE
            """, nativeQuery = true)
    List<UserEntity> findByRegistrationProviderAndUsernameForUpdate(String provider, String username);
}
