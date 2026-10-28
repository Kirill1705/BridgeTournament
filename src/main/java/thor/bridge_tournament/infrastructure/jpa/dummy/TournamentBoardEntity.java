package thor.bridge_tournament.infrastructure.jpa.dummy;

import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import jakarta.persistence.Column;

import java.io.Serializable;
import java.util.UUID;

@Entity
@Table(name = "tournament_boards")
public class TournamentBoardEntity {
    @EmbeddedId
    private Id id;

    @Embeddable
    public record Id(@Column(name = "tournament_id") UUID tournamentId,
                     @Column(name = "board_id") Integer boardId) implements Serializable {}
}
