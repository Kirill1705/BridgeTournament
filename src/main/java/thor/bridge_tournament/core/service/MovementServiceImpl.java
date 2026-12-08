package thor.bridge_tournament.core.service;

import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import thor.bridge_tournament.core.domain.CurrentTournamentManager;
import thor.bridge_tournament.core.domain.board.PairSide;
import thor.bridge_tournament.core.domain.movement.Movement;
import thor.bridge_tournament.core.domain.tournament.*;
import thor.bridge_tournament.core.domain.tournament.TournamentNode;
import thor.bridge_tournament.core.exception.BoardEntryStateException;
import thor.bridge_tournament.core.exception.BoardNotFoundException;
import thor.bridge_tournament.core.exception.BoardWithdrawalConfirmationRequiredException;
import thor.bridge_tournament.core.exception.InvalidBoardNumberException;
import thor.bridge_tournament.core.exception.TournamentAccessException;
import thor.bridge_tournament.core.mapping.TournamentMapper;
import thor.bridge_tournament.core.mapping.MovementMapper;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.movement.MovementDto;
import thor.bridge_tournament.core.port.dto.movement.PairMovementEntryDto;
import thor.bridge_tournament.core.port.dto.movement.PairMovementNextRoundInfo;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.input.MovementService;
import thor.bridge_tournament.core.port.output.TransactionalManager;
import thor.bridge_tournament.core.port.output.repository.*;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@AllArgsConstructor
@Slf4j
public class MovementServiceImpl implements MovementService {
    private final CurrentTournamentManager currentTournamentManager;
    private final TournamentNodeRepository tournamentGamesRepository;
    private final TransactionalManager transactionalManager;
    private final MovementRepository movementRepository;
    private final PairRepository pairRepository;
    private final BoardRepository boardRepository;
    private final BoardEntryRepository boardEntryRepository;
    private final TournamentTeamRepository teams;


    @Override
    public List<PairMovementEntryDto> getMovementCard(UUID userId) {
        Tournament tournament = currentTournamentManager.getByPlayerId(userId);
        return getMovementCard(userId, tournament);
    }

    @Override
    public List<PairMovementEntryDto> getMovementCardByTd(UUID tdId, UUID playerId) {
        Tournament tournament = currentTournamentManager.getByTd(tdId);
        if (!tournament.getTds().contains(tdId)) {
            throw new TournamentAccessException(tournament.getUuid(), TournamentAccessException.Reason.DIRECTOR_REQUIRED);
        }
        return getMovementCard(playerId, tournament);
    }

    private List<PairMovementEntryDto> getMovementCard(UUID userId, Tournament tournament) {
        tournament.checkWithMovement();
        List<TournamentNode> nodes = tournamentGamesRepository.getAllMovementsForPlayer(userId, tournament.getUuid());
        if (nodes.isEmpty() && (!tournament.isTeamMovement() || !belongsToTeam(tournament.getUuid(), userId))) {
            return List.of();
        }
        Map<Integer, PairMovementEntryDto> meetings = nodes.stream()
                .collect(Collectors.toMap(TournamentNode::round, node -> movementEntry(node, userId, node.boards())));
        // Use the whole tournament: this pair can have a bye in the last round too.
        int roundsCount = tournamentGamesRepository.getRoundsCount(tournament.getUuid());
        return java.util.stream.IntStream.rangeClosed(1, roundsCount)
                .mapToObj(round -> meetings.getOrDefault(round, PairMovementEntryDto.rest(round))).toList();
    }

    private boolean belongsToTeam(UUID tournamentId, UUID playerId) {
        List<UUID> registeredPairs = teams.findByTournamentId(tournamentId).stream()
                .flatMap(team -> java.util.stream.Stream.of(team.firstPairId(), team.secondPairId())).toList();
        return pairRepository.filterByIds(registeredPairs).stream()
                .anyMatch(pair -> pair.firstPlayer().id().equals(playerId) || pair.secondPlayer().id().equals(playerId));
    }

    @Override
    public PairMovementNextRoundInfo getMovementNextRound(UUID userId) {
        Tournament tournament = currentTournamentManager.getByPlayerId(userId);
        tournament.checkWithMovement();
        tournament.checkHasStarted();
        Optional<TournamentNode> scheduled = tournamentGamesRepository.findNextNodeForPlayer(userId, tournament.getUuid());
        if (scheduled.isEmpty()) {
            List<TournamentNode> nodes = tournamentGamesRepository.getAllMovementsForPlayer(userId, tournament.getUuid());
            Map<UUID, List<Integer>> withdrawn = tournamentGamesRepository.findWithdrawnUnplayedBoards(nodes.stream().map(TournamentNode::id).toList());
            List<PairMovementEntryDto> meetings = nodes.stream().filter(node -> withdrawn.containsKey(node.id()))
                    .map(node -> movementEntry(node, userId, withdrawn.get(node.id())))
                    .toList();
            if (meetings.isEmpty()) {
                throw new BoardEntryStateException(BoardEntryStateException.Reason.NO_UNRECORDED_BOARDS);
            }
            return new PairMovementNextRoundInfo(null, meetings.stream().flatMap(meeting -> meeting.boards().stream())
                    .distinct().sorted().toList(), meetings);
        }
        TournamentNode node = scheduled.get();
        return new PairMovementNextRoundInfo(movementEntry(node, userId, node.boards()),
                tournamentGamesRepository.getDealsNotPlayed(node.id()));
    }

    @Override
    public List<PairDto> getPairsForWithdrawal(UUID tdId) {
        Tournament tournament = currentTournamentManager.getByTd(tdId);
        tournament.checkDirector(tdId);
        tournament.checkBoardCanBeWithdrawn();
        if (!tournament.isWithMovement()) {
            return pairRepository.filterByIds(tournamentGamesRepository.findPairsWithFreeResults(tournament.getUuid()));
        }
        Set<UUID> scheduled = tournamentGamesRepository.findScheduledPlayerIds(tournament.getUuid());
        return pairRepository.filterByIds(currentTournamentManager.getTournamentRepository().getAllPairs(tournament.getUuid()))
                .stream().filter(pair -> scheduled.contains(pair.firstPlayer().id())).toList();
    }

    @Override
    public boolean withdrawBoard(UUID tdId, UUID playerId, int boardNumber, BoardEntryDto confirmedEntry) {
        return transactionalManager.executeTransactional(() -> {
            Tournament current = currentTournamentManager.getByTd(tdId);
            Tournament tournament = TournamentMapper.fromDto(currentTournamentManager.getTournamentRepository().getByIdForUpdate(current.getUuid()));
            tournament.checkDirector(tdId);
            tournament.checkBoardCanBeWithdrawn();
            if (boardNumber <= 0) throw new InvalidBoardNumberException(boardNumber);
            boolean scheduled = tournament.isWithMovement();
            BoardEntryStateException.Reason missingMeeting = scheduled
                    ? BoardEntryStateException.Reason.NO_MEETING_IN_SCHEDULE : BoardEntryStateException.Reason.NO_RESULT_FOR_PAIR;
            TournamentNode node = tournamentGamesRepository.findNode(playerId, tournament.getUuid(), boardNumber)
                    .filter(meeting -> scheduled ? meeting.round() > 0 : meeting.round() == 0)
                    .orElseThrow(() -> new BoardEntryStateException(missingMeeting));
            tournamentGamesRepository.lock(node.id());
            BoardDto board = boardRepository.findByTournament(tournament.getUuid(), boardNumber)
                    .orElseThrow(() -> new BoardNotFoundException(boardNumber));
            Optional<BoardEntryDto> saved = boardEntryRepository.findByMeeting(node.id(), board.id())
                    .flatMap(entry -> boardEntryRepository.findByIdForUpdate(entry.id()));
            if (saved.isPresent()) {
                if (!saved.get().equals(confirmedEntry)) {
                    throw new BoardWithdrawalConfirmationRequiredException(saved.get(), scheduled);
                }
                boardEntryRepository.softDelete(saved.get().id());
                tournamentGamesRepository.removeBoard(node.id(), boardNumber);
                log.info("Director {} removed board {} and entry {} from meeting {} in tournament {}", tdId, boardNumber, saved.get().id(), node.id(), tournament.getUuid());
                return true;
            }
            if (confirmedEntry != null) {
                throw new BoardEntryStateException(BoardEntryStateException.Reason.WITHDRAWAL_CHANGED);
            }
            if (!scheduled) {
                throw new BoardEntryStateException(BoardEntryStateException.Reason.NO_RESULT_FOR_PAIR);
            }
            tournamentGamesRepository.withdrawBoard(node.id(), boardNumber);
            log.info("Director {} deferred board {} in meeting {} in tournament {}", tdId, boardNumber, node.id(), tournament.getUuid());
            return false;
        });
    }

    @Override
    public void addMovement(MovementDto movementDto) {
        Movement movement = MovementMapper.fromDto(movementDto);
        Optional<UUID> movementOpt = movementRepository.find(movement.getPairsCount(), movementDto.roundsCount(), movementDto.type());
        transactionalManager.executeTransactional(() -> {
            if (movementOpt.isPresent()) {
                log.warn("Replacing movement");
                movementRepository.delete(movementOpt.get());
            }
            movementRepository.save(MovementMapper.toDto(movement));
        });
    }

    private PairMovementEntryDto movementEntry(TournamentNode node, UUID playerId, List<Integer> boards) {
        boolean playsNorthSouth = node.ns().firstPlayer().id().equals(playerId)
                || node.ns().secondPlayer().id().equals(playerId);
        PairDto opponents = playsNorthSouth ? node.ew() : node.ns();
        PairSide side = playsNorthSouth ? PairSide.NS : PairSide.EW;
        return new PairMovementEntryDto(node.round(), opponents, node.table(), boards, side);
    }

}
