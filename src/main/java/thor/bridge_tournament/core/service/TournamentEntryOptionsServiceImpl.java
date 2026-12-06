package thor.bridge_tournament.core.service;

import lombok.RequiredArgsConstructor;
import thor.bridge_tournament.core.domain.CurrentTournamentManager;
import thor.bridge_tournament.core.domain.tournament.Tournament;
import thor.bridge_tournament.core.domain.tournament.TournamentNode;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.exception.BoardNotFoundException;
import thor.bridge_tournament.core.exception.InvalidBoardNumberException;
import thor.bridge_tournament.core.exception.TournamentModeException;
import thor.bridge_tournament.core.exception.TournamentParticipationException;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.input.TournamentEntryOptionsService;
import thor.bridge_tournament.core.port.output.TransactionalManager;
import thor.bridge_tournament.core.port.output.repository.PairRepository;
import thor.bridge_tournament.core.port.output.repository.BoardRepository;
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
    private final BoardRepository boards;
    private final TransactionalManager transactions;

    @Override
    public DirectorEntryContext getDirectorEntryContext(UUID tdId) {
        Tournament tournament = current.getByTd(tdId);
        tournament.checkDirector(tdId);
        tournament.checkHasStarted();
        return new DirectorEntryContext(tournament.isWithMovement(), tournament.getStatus() == TournamentStatus.FINISHED);
    }

    @Override
    public List<PairDto> getAvailableOpponents(UUID playerId, int boardNumber) {
        return transactions.executeTransactional(() -> available(current.getByPlayerId(playerId), boardNumber, playerId, false));
    }

    @Override
    public List<PairDto> getAvailableOpponentsOutsideMovement(UUID playerId, int boardNumber) {
        return transactions.executeTransactional(() -> available(current.getByPlayerId(playerId), boardNumber, playerId, true));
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
            if (tournament.isWithMovement()) {
                throw new TournamentModeException(tournament.getUuid(), TournamentModeException.Requirement.FREE_MOVEMENT);
            }
            List<PairDto> participants = participants(tournament);
            if (firstPairPlayerId == null) {
                return participants;
            }
            PairDto first = findPair(tournament, participants, firstPairPlayerId);
            return participants.stream().filter(pair -> !pair.id().equals(first.id())).toList();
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

    private List<PairDto> available(Tournament tournament, int boardNumber, UUID firstPlayerId, boolean outsideMovement) {
        tournament.checkEntryAllowed();
        if (outsideMovement) tournament.checkWithMovement();
        checkBoardNumber(boardNumber);
        Set<UUID> scheduled = tournament.isWithMovement() && !outsideMovement ? nodes.findScheduledPlayerIds(tournament.getUuid()) : Set.of();
        if (scheduled.contains(firstPlayerId)) {
            throw new TournamentModeException(tournament.getUuid(), TournamentModeException.Requirement.FREE_MOVEMENT);
        }
        if (tournament.isWithMovement() && boards.findIdByTournament(tournament.getUuid(), boardNumber).isEmpty()) {
            throw new BoardNotFoundException(boardNumber);
        }
        List<PairDto> participants = participants(tournament);
        PairDto own = findPair(tournament, participants, firstPlayerId);
        Set<UUID> occupied = nodes.findPlayedPairIds(tournament.getUuid(), boardNumber);
        if (occupied.contains(own.id())) {
            return List.of();
        }
        // Rejected entries leave the meeting in place: only its original pairs may resubmit it.
        List<TournamentNode> meetings = nodes.findByBoardNumber(tournament.getUuid(), boardNumber);
        return participants.stream().filter(pair -> !occupied.contains(pair.id()) && !scheduled.contains(pair.firstPlayer().id()))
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
