package thor.bridge_tournament.infrastructure.jpa;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import java.util.Map;
import java.util.HashMap;

@Entity
@Table(name = "boards")
@Getter
@Setter
@NoArgsConstructor
public class BoardEntity extends BaseEntity {
    @Id
    @Column(name = "id", updatable = false, nullable = false)
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(name = "number")
    private int number;

    @Column(name = "dealer")
    private String dealer;

    @Column(name = "vulnerable")
    private String vulnerable;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "board_hands", joinColumns = @JoinColumn(name = "board_id"))
    @MapKeyColumn(name = "direction", length = 1)
    @Column(name = "cards", nullable = false, length = 16)
    private Map<String, String> hands = new HashMap<>();

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "board_double_dummy", joinColumns = @JoinColumn(name = "board_id"))
    @MapKeyColumn(name = "direction", length = 1)
    private Map<String, DoubleDummyTricksEntity> doubleDummy = new HashMap<>();
}
