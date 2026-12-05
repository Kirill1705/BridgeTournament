package thor.bridge_tournament.infrastructure.jpa;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.UUID;

@Entity
@Table(name = "users")
@Getter
@Setter
@NoArgsConstructor
public class UserEntity extends BaseEntity {
    @Id
    @Column(name = "id", updatable = false, nullable = false)
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "name", nullable = false)
    private String name;

    @Column(name = "surname", nullable = false)
    private String surname;

    @Column(name = "username")
    private String username;

    @Column(name = "registration_provider", length = 32)
    private String registrationProvider;

    @Column(name = "sport_category", columnDefinition = "numeric")
    private Double sportCategory;

    @Column(name = "externally_available", nullable = false)
    private boolean externallyAvailable = true;

    @Column(name = "scope_tournament_id")
    private UUID scopeTournamentId;
}
