package thor.bridge_tournament.core.service;

import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import thor.bridge_tournament.core.domain.BoardEntryManager;
import thor.bridge_tournament.core.domain.CurrentTournamentManager;
import thor.bridge_tournament.core.domain.board.Board;
import thor.bridge_tournament.core.domain.board.BoardEntry;
import thor.bridge_tournament.core.domain.movement.Movement;
import thor.bridge_tournament.core.domain.tournament.*;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.exception.BoardNotFoundException;
import thor.bridge_tournament.core.mapping.BoardEntryMapper;
import thor.bridge_tournament.core.mapping.BoardMapper;
import thor.bridge_tournament.core.mapping.MovementMapper;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.board.PairBoardResult;
import thor.bridge_tournament.core.port.dto.board.RawBoardEntry;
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
import java.util.UUID;
import java.util.stream.Collectors;

@AllArgsConstructor
@Slf4j
public class MovementServiceImpl implements MovementService {
    private final CurrentTournamentManager currentTournamentManager;
    private final TournamentNodeRepository tournamentGamesRepository;
    private final TransactionalManager transactionalManager;
    private final MovementRepository movementRepository;


    @Override
    public List<PairMovementEntryDto> getMovementCard(UUID userId) {
        Tournament tournament = currentTournamentManager.getByPlayerId(userId);
        return getMovementCard(userId, tournament);
    }

    @Override
    public List<PairMovementEntryDto> getMovementCardByTd(UUID tdId, UUID playerId) {
        Tournament tournament = currentTournamentManager.getByTd(tdId);
        if (!tournament.getTds().contains(tdId)) {
            throw new DomainValidationException("Карточку движения других игроков может просматривать только судья турнира");
        }
        return getMovementCard(playerId, tournament);
    }

    private List<PairMovementEntryDto> getMovementCard(UUID userId, Tournament tournament) {
        tournament.checkWithMovement();
        List<TournamentNode> nodes = tournamentGamesRepository.getAllMovementsForPlayer(userId, tournament.getUuid());
        if (nodes.isEmpty()) {
            return List.of();
        }
        Map<Integer, PairMovementEntryDto> meetings = nodes.stream()
                .collect(Collectors.toMap(TournamentNode::round, node -> new PairMovementEntryDto(
                        node.round(),
                        getOpponents(node, userId),
                        node.table(),
                        node.boards()
                )));
        // Use the whole tournament: this pair can have a bye in the last round too.
        int roundsCount = tournamentGamesRepository.getRoundsCount(tournament.getUuid());
        return java.util.stream.IntStream.rangeClosed(1, roundsCount)
                .mapToObj(round -> meetings.getOrDefault(round, PairMovementEntryDto.rest(round))).toList();
    }

    @Override
    public PairMovementNextRoundInfo getMovementNextRound(UUID userId) {
        Tournament tournament = currentTournamentManager.getByPlayerId(userId);
        tournament.checkWithMovement();
        tournament.checkHasStarted();
        TournamentNode node = tournamentGamesRepository.findNextNodeForPlayer(userId, tournament.getUuid())
                .orElseThrow(() -> new DomainValidationException("Для вас нет незаписанных сдач в расписании турнира"));
        PairDto opponents = getOpponents(node, userId);
        return new PairMovementNextRoundInfo(new PairMovementEntryDto(
                node.round(),
                opponents,
                node.table(),
                node.boards()
        ), tournamentGamesRepository.getDealsNotPlayed(node.id()));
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

    private PairDto getOpponents(TournamentNode node, UUID playerId) {
        if (node.ns().firstPlayer().id().equals(playerId) || node.ns().secondPlayer().id().equals(playerId)) {
            return node.ew();
        }
        return node.ns();
    }

}
