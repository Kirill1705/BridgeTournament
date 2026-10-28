package thor.bridge_tournament.infrastructure.jpa.dummy;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import java.io.Serializable;
import java.util.UUID;

@Entity
@Table(name = "tournament_node_boards")
public class TournamentNodeBoardEntity {
    @EmbeddedId
    private Id id;

    private boolean withdrawn;

    @Embeddable
    public record Id(@Column(name = "node_id") UUID nodeId,
                     @Column(name = "board_number") int boardNumber) implements Serializable {}
}
