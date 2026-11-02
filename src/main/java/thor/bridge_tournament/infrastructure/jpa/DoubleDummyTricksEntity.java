package thor.bridge_tournament.infrastructure.jpa;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Embeddable
@Getter
@Setter
@NoArgsConstructor
public class DoubleDummyTricksEntity {
    @Column(nullable = false)
    private int clubs;
    @Column(nullable = false)
    private int diamonds;
    @Column(nullable = false)
    private int hearts;
    @Column(nullable = false)
    private int spades;
    @Column(name = "no_trump", nullable = false)
    private int noTrump;
}
