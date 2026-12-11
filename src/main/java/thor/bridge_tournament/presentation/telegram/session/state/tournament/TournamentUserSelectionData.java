package thor.bridge_tournament.presentation.telegram.session.state.tournament;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.Setter;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentSummaryDto;
import thor.bridge_tournament.core.port.input.TournamentService.PlayerRemoval;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Getter
@RequiredArgsConstructor
public class TournamentUserSelectionData {
    public enum Action { DIRECTOR, PLAYER, PAIR, DIRECTOR_PAIR, REMOVE_PLAYER, CHANGE_PLAYER }

    private final Action action;
    private final List<UserDto> candidates;
    private final List<UserDto> selected = new ArrayList<>();
    @Setter
    private UserDto director;
    @Setter
    private TournamentSummaryDto tournament;
    @Setter
    private boolean cancelled;
    @Setter
    private boolean bindingRestored;
    @Setter
    private UUID registrationTournamentId;
    @Setter
    private UserDto newPartner;
    @Setter
    private PlayerRemoval playerRemoval;

    public int requiredUsers() {
        return action == Action.PAIR || action == Action.DIRECTOR_PAIR || action == Action.CHANGE_PLAYER ? 2 : 1;
    }

    public boolean isComplete() {
        return cancelled || bindingRestored || (selected.size() == requiredUsers()
                && (action != Action.PLAYER && action != Action.PAIR || hasTournament()));
    }

    public boolean hasTournament() {
        return director != null || tournament != null;
    }

    public List<UserDto> remaining() {
        return candidates.stream().filter(candidate -> selected.stream()
                .noneMatch(user -> user.id().equals(candidate.id()))).toList();
    }
}
