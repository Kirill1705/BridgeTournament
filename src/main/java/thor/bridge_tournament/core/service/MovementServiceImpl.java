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
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.exception.ResourceNotFoundException;
import thor.bridge_tournament.core.exception.TournamentAccessException;
import thor.bridge_tournament.core.mapping.BoardEntryMapper;
import thor.bridge_tournament.core.mapping.TournamentMapper;
import thor.bridge_tournament.core.mapping.MovementMapper;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.movement.MovementDto;
import thor.bridge_tournament.core.port.dto.movement.MovementTemplateDto;
import thor.bridge_tournament.core.port.dto.movement.MovementTemplateSummaryDto;
import thor.bridge_tournament.core.port.dto.movement.PairMovementEntryDto;
import thor.bridge_tournament.core.port.dto.movement.PairMovementNextRoundInfo;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.input.MovementService;
import thor.bridge_tournament.core.port.output.TransactionalManager;
import thor.bridge_tournament.core.port.output.repository.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Function;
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
        List<TournamentNode> nodes = tournamentGamesRepository.getAllMovementsForPlayer(userId, tournament.getUuid());
        if (nodes.isEmpty() && (!tournament.isTeamMovement() || !belongsToTeam(tournament.getUuid(), userId))) {
            return List.of();
        }
        Map<Integer, List<PairMovementEntryDto>> meetings = movementEntries(nodes, userId, TournamentNode::boards).stream()
                .collect(Collectors.groupingBy(PairMovementEntryDto::round));
        return tournamentGamesRepository.findScheduledRounds(tournament.getUuid()).stream()
                .flatMap(round -> meetings.getOrDefault(round, List.of(PairMovementEntryDto.rest(round))).stream()).toList();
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
        tournament.checkHasStarted();
        List<TournamentNode> nodes = tournamentGamesRepository.getAllMovementsForPlayer(userId, tournament.getUuid());
        List<UUID> nodeIds = nodes.stream().map(TournamentNode::id).toList();
        Map<UUID, List<Integer>> unplayed = tournamentGamesRepository.findUnplayedBoards(nodeIds);
        if (!unplayed.isEmpty()) {
            int round = nodes.stream().filter(node -> unplayed.containsKey(node.id()))
                    .mapToInt(TournamentNode::round).min().orElseThrow();
            List<TournamentNode> roundNodes = nodes.stream().filter(node -> node.round() == round).toList();
            List<PairMovementEntryDto> meetings = movementEntries(roundNodes, userId, TournamentNode::boards);
            List<Integer> boards = roundNodes.stream().flatMap(node -> unplayed.getOrDefault(node.id(), List.of()).stream())
                    .distinct().sorted().toList();
            return new PairMovementNextRoundInfo(meetings.getFirst(), boards, List.of(), meetings.subList(1, meetings.size()));
        }
        Map<UUID, List<Integer>> withdrawn = tournamentGamesRepository.findWithdrawnUnplayedBoards(nodeIds);
        List<PairMovementEntryDto> meetings = movementEntries(nodes, userId, node -> withdrawn.getOrDefault(node.id(), List.of()));
        if (meetings.isEmpty()) {
            throw new BoardEntryStateException(BoardEntryStateException.Reason.NO_UNRECORDED_BOARDS);
        }
        return new PairMovementNextRoundInfo(null, meetings.stream().flatMap(meeting -> meeting.boards().stream())
                .distinct().sorted().toList(), meetings);
    }

    @Override
    public List<PairDto> getPairsForWithdrawal(UUID tdId) {
        Tournament tournament = currentTournamentManager.getByTd(tdId);
        tournament.checkDirector(tdId);
        tournament.checkBoardCanBeWithdrawn();
        return pairRepository.filterByIds(tournamentGamesRepository.findPairsForWithdrawal(tournament.getUuid()));
    }

    @Override
    public boolean withdrawBoard(UUID tdId, UUID playerId, int boardNumber, BoardEntryDto confirmedEntry) {
        return transactionalManager.executeTransactional(() -> {
            Tournament current = currentTournamentManager.getByTd(tdId);
            Tournament tournament = TournamentMapper.fromDto(currentTournamentManager.getTournamentRepository().getByIdForUpdate(current.getUuid()));
            tournament.checkDirector(tdId);
            tournament.checkBoardCanBeWithdrawn();
            if (boardNumber <= 0) throw new InvalidBoardNumberException(boardNumber);
            BoardEntryStateException.Reason missingMeeting = tournament.hasSchedule()
                    ? BoardEntryStateException.Reason.NO_MEETING_IN_SCHEDULE : BoardEntryStateException.Reason.NO_RESULT_FOR_PAIR;
            TournamentNode node = tournamentGamesRepository.findNode(playerId, tournament.getUuid(), boardNumber)
                    .orElseThrow(() -> new BoardEntryStateException(missingMeeting));
            boolean scheduled = node.round() > 0;
            tournamentGamesRepository.lock(node.id());
            BoardDto board = boardRepository.findByTournament(tournament.getUuid(), boardNumber)
                    .orElseThrow(() -> new BoardNotFoundException(boardNumber));
            Optional<BoardEntryDto> saved = boardEntryRepository.findByMeeting(node.id(), board.id())
                    .flatMap(entry -> boardEntryRepository.findByIdForUpdate(entry.id()));
            if (saved.isPresent()) {
                BoardEntryDto currentEntry = BoardEntryMapper.withCalculatedPoints(saved.get());
                if (!currentEntry.equals(confirmedEntry)) {
                    if (confirmedEntry != null) {
                        log.info("Board withdrawal rejected: director={} tournament={} board={} meeting={} "
                                        + "confirmedEntry={} confirmedRevision={} currentEntry={} currentRevision={} pointsMatch={}",
                                tdId, tournament.getUuid(), boardNumber, node.id(), confirmedEntry.id(), confirmedEntry.revision(),
                                currentEntry.id(), currentEntry.revision(), confirmedEntry.points() == currentEntry.points());
                    }
                    throw new BoardWithdrawalConfirmationRequiredException(currentEntry, scheduled);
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
        transactionalManager.executeTransactional(() -> {
            movementRepository.lockTemplate(movement.getPairsCount(), movementDto.roundsCount(), movementDto.type());
            Optional<UUID> movementOpt = movementRepository.find(movement.getPairsCount(), movementDto.roundsCount(), movementDto.type());
            if (movementOpt.isPresent()) {
                log.warn("Replacing movement");
                movementRepository.delete(movementOpt.get());
            }
            movementRepository.save(MovementMapper.toDto(movement));
        });
    }

    @Override
    public void addMovementTemplate(UUID authorId, String authorLabel, String description, MovementDto movementDto) {
        Movement movement;
        try {
            movement = MovementMapper.fromDto(movementDto);
        } catch (IllegalArgumentException error) {
            throw new DomainValidationException("Неизвестный тип движения.");
        }
        String title = description == null ? "" : description.strip();
        if (title.codePointCount(0, title.length()) > 100 || title.codePoints().anyMatch(Character::isISOControl)) {
            throw new DomainValidationException("Описание движения должно помещаться в одну строку до 100 символов.");
        }
        String label = authorLabel == null ? null : authorLabel.strip();
        if (label != null && (label.codePointCount(0, label.length()) > 120 || label.codePoints().anyMatch(Character::isISOControl))) {
            throw new DomainValidationException("Имя автора шаблона должно помещаться в одну строку до 120 символов.");
        }
        transactionalManager.executeTransactional(() -> movementRepository.saveTemplate(
                new MovementTemplateDto(null, authorId, label, title.isEmpty() ? null : title, MovementMapper.toDto(movement))));
    }

    @Override
    public List<MovementTemplateSummaryDto> getPersonalTemplates(UUID authorId) {
        return movementRepository.findPersonalTemplates(authorId);
    }

    @Override
    public MovementTemplateDto getPersonalTemplate(UUID authorId, UUID templateId) {
        return movementRepository.findPersonalTemplate(authorId, templateId)
                .orElseThrow(() -> new ResourceNotFoundException("Личный шаблон движения не найден."));
    }

    private List<PairMovementEntryDto> movementEntries(List<TournamentNode> nodes, UUID playerId,
                                                       Function<TournamentNode, List<Integer>> selectBoards) {
        Map<PairMovementEntryDto, Set<Integer>> meetings = new LinkedHashMap<>();
        for (TournamentNode node : nodes) {
            List<Integer> boards = selectBoards.apply(node);
            if (!boards.isEmpty()) {
                meetings.computeIfAbsent(movementEntry(node, playerId), ignored -> new TreeSet<>()).addAll(boards);
            }
        }
        return meetings.entrySet().stream().map(entry -> {
            PairMovementEntryDto meeting = entry.getKey();
            return new PairMovementEntryDto(meeting.round(), meeting.opponents(), meeting.table(),
                    List.copyOf(entry.getValue()), meeting.pairSide());
        }).toList();
    }

    private PairMovementEntryDto movementEntry(TournamentNode node, UUID playerId) {
        boolean playsNorthSouth = node.ns().firstPlayer().id().equals(playerId)
                || node.ns().secondPlayer().id().equals(playerId);
        PairDto opponents = playsNorthSouth ? node.ew() : node.ns();
        PairSide side = playsNorthSouth ? PairSide.NS : PairSide.EW;
        return new PairMovementEntryDto(node.round(), opponents, node.table(), List.of(), side);
    }

}
