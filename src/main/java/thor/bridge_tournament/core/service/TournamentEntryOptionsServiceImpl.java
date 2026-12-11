package thor.bridge_tournament.core.service;

import lombok.RequiredArgsConstructor;
import thor.bridge_tournament.core.domain.CurrentTournamentManager;
import thor.bridge_tournament.core.domain.tournament.Tournament;
import thor.bridge_tournament.core.domain.tournament.TournamentNode;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.exception.InvalidBoardNumberException;
import thor.bridge_tournament.core.exception.TournamentParticipationException;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.input.TournamentEntryOptionsService;
import thor.bridge_tournament.core.port.output.TransactionalManager;
import thor.bridge_tournament.core.port.output.repository.PairRepository;
import thor.bridge_tournament.core.port.output.repository.TournamentNodeRepository;

import java.util.List;
import java.util.UUID;
import java.util.Set;
import java.util.Objects;
import java.util.stream.Stream;

@RequiredArgsConstructor
public class TournamentEntryOptionsServiceImpl implements TournamentEntryOptionsService {
    private final CurrentTournamentManager current;
    private final PairRepository pairs;
    private final TournamentNodeRepository nodes;
    private final TransactionalManager transactions;

    @Override
    public DirectorEntryContext getDirectorEntryContext(UUID tdId) {
        Tournament tournament = current.getByTd(tdId);
        tournament.checkDirector(tdId);
        tournament.checkHasStarted();
        return new DirectorEntryContext(tournament.hasSchedule(), tournament.getStatus() == TournamentStatus.FINISHED);
    }

    @Override
    public List<PairDto> getAvailableOpponents(UUID playerId, int boardNumber) {
        return transactions.executeTransactional(() -> available(current.getByPlayerId(playerId), boardNumber, playerId));
    }

    @Override
    public List<PairDto> getAvailableOpponentsOutsideMovement(UUID playerId, int boardNumber) {
        return transactions.executeTransactional(() -> available(current.getByPlayerId(playerId), boardNumber, playerId));
    }

    @Override
    public List<PairDto> getAvailablePairsByTd(UUID tdId, int boardNumber, UUID firstPairPlayerId) {
        return transactions.executeTransactional(() -> {
            Tournament tournament = current.getByTd(tdId);
            tournament.checkDirector(tdId);
            tournament.checkHasStarted();
            checkBoardNumber(boardNumber);
            if (tournament.getStatus() == TournamentStatus.FINISHED) {
                List<TournamentNode> meetings = nodes.findRecordedMeetings(tournament.getUuid(), boardNumber);
                if (firstPairPlayerId == null) {
                    return meetings.stream().flatMap(node -> Stream.of(node.ns(), node.ew())).distinct().toList();
                }
                return meetings.stream().map(node -> opponent(node, firstPairPlayerId)).filter(Objects::nonNull).distinct().toList();
            }
            List<PairDto> participants = participants(tournament);
            if (firstPairPlayerId == null) {
                return participants;
            }
            PairDto first = findPair(tournament, participants, firstPairPlayerId);
            List<TournamentNode> scheduled = nodes.findByBoardNumber(tournament.getUuid(), boardNumber).stream()
                    .filter(node -> node.round() > 0).toList();
            return scheduled.stream().map(node -> opponent(node, firstPairPlayerId)).filter(Objects::nonNull).findFirst()
                    .map(List::of)
                    .orElseGet(() -> participants.stream().filter(pair -> !pair.id().equals(first.id()))
                            .filter(pair -> scheduled.stream().noneMatch(node -> hasPair(node, pair.id()))).toList());
        });
    }

    private PairDto opponent(TournamentNode node, UUID playerId) {
        if (contains(node.ns(), playerId)) return node.ew();
        return contains(node.ew(), playerId) ? node.ns() : null;
    }

    private void checkBoardNumber(int boardNumber) {
        if (boardNumber <= 0) {
            throw new InvalidBoardNumberException(boardNumber);
        }
    }

    private List<PairDto> participants(Tournament tournament) {
        return pairs.filterByIds(current.getTournamentRepository().getAllPairs(tournament.getUuid()));
    }

    private PairDto findPair(Tournament tournament, List<PairDto> participants, UUID playerId) {
        return participants.stream().filter(pair -> contains(pair, playerId)).findFirst()
                .orElseThrow(() -> new TournamentParticipationException(tournament.getUuid(), TournamentParticipationException.Reason.PAIR_REQUIRED));
    }

    private List<PairDto> available(Tournament tournament, int boardNumber, UUID firstPlayerId) {
        tournament.checkEntryAllowed();
        checkBoardNumber(boardNumber);
        List<PairDto> participants = participants(tournament);
        PairDto own = findPair(tournament, participants, firstPlayerId);
        Set<UUID> occupied = nodes.findPlayedPairIds(tournament.getUuid(), boardNumber);
        if (occupied.contains(own.id())) {
            return List.of();
        }
        // Rejected entries leave the meeting in place: only its original pairs may resubmit it.
        List<TournamentNode> meetings = nodes.findByBoardNumber(tournament.getUuid(), boardNumber);
        return participants.stream().filter(pair -> !occupied.contains(pair.id()))
                .filter(pair -> compatible(own, pair, meetings)).toList();
    }

    private boolean compatible(PairDto first, PairDto second, List<TournamentNode> meetings) {
        return !first.id().equals(second.id()) && meetings.stream()
                .filter(node -> hasPair(node, first.id()) || hasPair(node, second.id()))
                .allMatch(node -> node.round() == 0 && hasPair(node, first.id()) && hasPair(node, second.id()));
    }

    private boolean contains(PairDto pair, UUID playerId) {
        return pair.firstPlayer().id().equals(playerId) || pair.secondPlayer().id().equals(playerId);
    }

    private boolean hasPair(TournamentNode node, UUID pairId) {
        return node.ns().id().equals(pairId) || node.ew().id().equals(pairId);
    }
}
