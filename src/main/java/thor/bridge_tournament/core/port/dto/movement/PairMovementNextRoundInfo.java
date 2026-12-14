package thor.bridge_tournament.core.port.dto.movement;

import java.util.List;

/** movementEntry отсутствует, когда остались только снятые сдачи для доигрывания. */
public record PairMovementNextRoundInfo(PairMovementEntryDto movementEntry, List<Integer> dealsNotPlayed,
                                       List<PairMovementEntryDto> withdrawnMeetings,
                                       List<PairMovementEntryDto> additionalMeetings) {
    public PairMovementNextRoundInfo(PairMovementEntryDto movementEntry, List<Integer> dealsNotPlayed) {
        this(movementEntry, dealsNotPlayed, List.of());
    }

    public PairMovementNextRoundInfo(PairMovementEntryDto movementEntry, List<Integer> dealsNotPlayed,
                                     List<PairMovementEntryDto> withdrawnMeetings) {
        this(movementEntry, dealsNotPlayed, withdrawnMeetings, List.of());
    }
}
