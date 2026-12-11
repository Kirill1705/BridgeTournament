package thor.bridge_tournament.infrastructure.jpa;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Formula;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;

import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "tournaments")
@Getter
@Setter
@NoArgsConstructor
public class TournamentEntity extends BaseEntity {
    @Id
    @Column(name = "id", updatable = false, nullable = false)
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "owner_id")
    private UUID ownerId;

    @Column(name = "count_type")
    private String countType;

    @Column(name = "boards")
    private Integer boards;

    @Column(name = "rounds")
    private Integer rounds;

    @Column(name = "name")
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private TournamentStatus status = TournamentStatus.CREATED;

    @Formula("""
            EXISTS (SELECT 1 FROM tournament_nodes tn JOIN tournament_node_boards tnb ON tnb.node_id = tn.id
                    WHERE tn.tournament_id = id AND tn.round > 0)
            """)
    private boolean hasSchedule = false;

    @Formula("""
            EXISTS (SELECT 1 FROM tournament_nodes tn JOIN tournament_node_boards tnb ON tnb.node_id = tn.id
                    WHERE tn.tournament_id = id AND tn.round > 0 AND tn.team_movement)
            """)
    private boolean teamMovement;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(
            name = "tournament_tds",
            joinColumns = @JoinColumn(name = "tournament_id")
    )
    @Column(name = "td_id")
    private List<UUID> tds;
}
