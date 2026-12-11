package thor.bridge_tournament.core.domain.movement;

import thor.bridge_tournament.core.domain.board.BoardEntryStatus;

import java.util.List;
import java.util.Set;
import java.util.UUID;

public record ScheduledBoard(Placement placement, UUID meetingId, UUID entryId, Integer revision,
                             BoardEntryStatus status, boolean withdrawn, List<UUID> players) {

    public record Placement(int board, int round, int table, UUID ns, UUID ew, boolean team) {
        public boolean hasPair(UUID pairId) {
            return ns.equals(pairId) || ew.equals(pairId);
        }

        public boolean hasPairs(UUID first, UUID second) {
            return hasPair(first) && hasPair(second);
        }

        public boolean hasSharedPair(Placement other) {
            return hasPair(other.ns()) || hasPair(other.ew());
        }

        public boolean conflicts(Placement other) {
            if (board == other.board() && hasSharedPair(other)) return true;
            if (round == 0 || round != other.round()) return false;
            if (table == other.table()) return !hasPairs(other.ns(), other.ew());
            return board == other.board() || hasSharedPair(other);
        }
    }

    public boolean conflicts(Placement candidate, Set<UUID> candidatePlayers) {
        return candidate.conflicts(placement) || (candidate.board() == placement.board()
                || candidate.round() == placement.round() && candidate.table() != placement.table())
                && players.stream().anyMatch(candidatePlayers::contains);
    }

    public boolean played() {
        return status == BoardEntryStatus.APPROVED;
    }

    public boolean draft() {
        return status == BoardEntryStatus.DRAFT;
    }
}
