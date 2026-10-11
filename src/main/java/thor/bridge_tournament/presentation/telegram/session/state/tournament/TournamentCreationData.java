package thor.bridge_tournament.presentation.telegram.session.state.tournament;

import lombok.Data;

@Data
public class TournamentCreationData {
    private Integer boards;
    private String countType;
    private String name;
    private Integer rounds;
    private boolean withMovement = false;
}
