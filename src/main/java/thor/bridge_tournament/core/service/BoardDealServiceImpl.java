package thor.bridge_tournament.core.service;

import lombok.RequiredArgsConstructor;
import thor.bridge_tournament.core.domain.CurrentTournamentManager;
import thor.bridge_tournament.core.domain.board.Board;
import thor.bridge_tournament.core.domain.board.Deal;
import thor.bridge_tournament.core.domain.board.Direction;
import thor.bridge_tournament.core.domain.card.Hand;
import thor.bridge_tournament.core.domain.tournament.Tournament;
import thor.bridge_tournament.core.exception.BoardNotFoundException;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.exception.HandOverwriteConfirmationRequiredException;
import thor.bridge_tournament.core.exception.TournamentNotFoundException;
import thor.bridge_tournament.core.mapping.BoardMapper;
import thor.bridge_tournament.core.mapping.TournamentMapper;
import thor.bridge_tournament.core.mapping.DealMapper;
import thor.bridge_tournament.core.mapping.DoubleDummyMapper;
import thor.bridge_tournament.core.port.input.BoardDealService;
import thor.bridge_tournament.core.port.dto.board.BoardDetailsDto;
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.board.BoardHandContextDto;
import thor.bridge_tournament.core.port.dto.board.BoardHandResultDto;
import thor.bridge_tournament.core.port.dto.board.DealDto;
import thor.bridge_tournament.core.port.dto.board.DoubleDummyDto;
import thor.bridge_tournament.core.port.output.PbnReader;
import thor.bridge_tournament.core.port.output.TransactionalManager;
import thor.bridge_tournament.core.port.output.repository.BoardRepository;

import java.util.HashMap;
import java.util.ArrayList;
import java.util.UUID;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.Map;
import java.util.Set;
import java.util.Optional;

@RequiredArgsConstructor
public class BoardDealServiceImpl implements BoardDealService {
    private final CurrentTournamentManager current;
    private final BoardRepository boards;
    private final PbnReader reader;
    private final TransactionalManager transactions;

    @Override
    public BoardHandContextDto getHandContext(UUID userId) {
        HandTarget target = handTarget(userId, false);
        return new BoardHandContextDto(target.tournament().getUuid(), target.tournament().getName(), target.directorFallback());
    }

    @Override
    public String getHandForEntry(UUID userId, UUID tournamentId, int boardNumber, Direction direction) {
        checkHandInput(boardNumber, direction);
        Tournament tournament = handTournament(userId, tournamentId, false);
        Optional<BoardDto> board = boards.findByTournament(tournamentId, boardNumber);
        if (board.isEmpty() && tournament.isWithMovement()) throw new BoardNotFoundException(boardNumber);
        String previousHand = board.map(BoardDto::deal).map(deal -> deal.hands().get(direction.name())).orElse(null);
        checkHandOverwriteAllowed(tournament, previousHand != null);
        return previousHand;
    }

    @Override
    public BoardHandResultDto setHand(UUID userId, UUID tournamentId, int boardNumber, Direction direction,
                                     String value, String confirmedPreviousHand) {
        checkHandInput(boardNumber, direction);
        Hand hand = Hand.fromPbn(value == null ? null : value.strip());
        return transactions.executeTransactional(() -> {
            Tournament tournament = handTournament(userId, tournamentId, true);
            BoardDto board = boards.findByTournamentForUpdate(tournamentId, boardNumber).orElseGet(() -> {
                if (tournament.isWithMovement()) throw new BoardNotFoundException(boardNumber);
                return addBoard(tournamentId, boardNumber);
            });
            Deal previous = DealMapper.fromDto(board.deal());
            Hand previousHand = previous == null ? null : previous.hands().get(direction);
            checkHandOverwriteAllowed(tournament, previousHand != null);
            Deal updated = previous == null ? new Deal(Map.of(direction, hand)) : previous.withHand(direction, hand);
            if (previousHand != null && !previousHand.toPbn().equals(confirmedPreviousHand)) {
                throw new HandOverwriteConfirmationRequiredException(previousHand.toPbn());
            }
            Deal completed = updated.completeMissingHand();
            Direction restored = completed.hands().keySet().stream()
                    .filter(side -> !updated.hands().containsKey(side)).findFirst().orElse(null);
            boolean replaced = previousHand != null && !previousHand.equals(hand);
            boards.saveDetails(Map.of(board.id(), new BoardDetailsDto(DealMapper.toDto(completed),
                    replaced ? null : board.doubleDummy())));
            return new BoardHandResultDto(restored, restored == null ? null : completed.hands().get(restored).toPbn());
        });
    }

    private void checkHandInput(int boardNumber, Direction direction) {
        if (direction == null) throw new DomainValidationException("Выберите сторону руки: N, E, S или W.");
        new Board(boardNumber);
    }

    private Tournament handTournament(UUID userId, UUID tournamentId, boolean forUpdate) {
        Tournament tournament = handTarget(userId, forUpdate).tournament();
        if (!tournament.getUuid().equals(tournamentId)) {
            throw new DomainValidationException("Текущий турнир изменился. Повторите команду /hand.");
        }
        return tournament;
    }

    private void checkHandOverwriteAllowed(Tournament tournament, boolean hasHand) {
        if (!tournament.canSetDeal(hasHand)) {
            throw new DomainValidationException("Турнир завершён. Можно только заполнять отсутствующие руки, перезапись запрещена.");
        }
    }

    private HandTarget handTarget(UUID userId, boolean forUpdate) {
        Optional<UUID> player = current.getCurrentTournamentRepository().getTournamentIdByPlayer(userId);
        UUID tournamentId = player.or(() -> current.getCurrentTournamentRepository().getTournamentIdByTd(userId))
                .orElseThrow(() -> new TournamentNotFoundException(userId));
        Tournament tournament = TournamentMapper.fromDto(forUpdate
                ? current.getTournamentRepository().getByIdForUpdate(tournamentId)
                : current.getTournamentRepository().getById(tournamentId));
        if (player.isEmpty()) tournament.checkDirector(userId);
        else if (!tournament.getTds().contains(userId)
                && !current.getTournamentRepository().getAllPlayerIds(tournamentId).contains(userId)) {
            throw new DomainValidationException("Вы больше не участвуете в этом турнире.");
        }
        tournament.checkHandCanBeEntered(userId);
        return new HandTarget(tournament, player.isEmpty());
    }

    private record HandTarget(Tournament tournament, boolean directorFallback) {}

    @Override
    public int addPbn(UUID tdId, String pbn) {
        Map<Integer, BoardDetailsDto> deals = reader.read(pbn);
        return transactions.executeTransactional(() -> {
            Tournament tournament = TournamentMapper.fromDto(current.getTournamentRepository()
                    .getByIdForUpdate(current.getByTd(tdId).getUuid()));
            tournament.checkDirector(tdId);
            var tournamentBoards = new ArrayList<>(boards.getBoardsForTournament(tournament.getUuid()));
            if (!tournament.isWithMovement()) {
                Set<Integer> numbers = tournamentBoards.stream().map(BoardDto::number).collect(Collectors.toSet());
                for (int number : deals.keySet()) {
                    if (!numbers.contains(number)) tournamentBoards.add(addBoard(tournament.getUuid(), number));
                }
            }
            var updates = new HashMap<Integer, BoardDetailsDto>();
            for (BoardDto board : tournamentBoards) {
                BoardDetailsDto incoming = deals.get(board.number());
                if (incoming == null) continue;
                DealDto deal = DealMapper.toDto(DealMapper.fromDto(incoming.deal()));
                DoubleDummyDto analysis = DoubleDummyMapper.toDto(DoubleDummyMapper.fromDto(incoming.doubleDummy()));
                boolean dealChanged = deal != null && !Objects.equals(board.deal(), deal);
                boolean setDeal = deal != null && tournament.canSetDeal(board.deal() != null);
                if (!setDeal && deal != null && board.deal() != null
                        && deal.hands().size() > board.deal().hands().size()) {
                    setDeal = board.deal().hands().entrySet().stream()
                            .allMatch(hand -> hand.getValue().equals(deal.hands().get(hand.getKey())));
                }
                // A table from a different deal cannot be attached to a frozen board.
                if (dealChanged && !setDeal) continue;
                boolean setAnalysis = analysis != null && tournament.canSetDeal(board.doubleDummy() != null);
                if (!setDeal && !setAnalysis) continue;
                boolean replacedKnownHand = dealChanged && board.deal() != null && board.deal().hands().entrySet().stream()
                        .anyMatch(hand -> !hand.getValue().equals(deal.hands().get(hand.getKey())));
                if (!setAnalysis) analysis = replacedKnownHand ? null : board.doubleDummy();
                updates.put(board.id(), new BoardDetailsDto(setDeal ? deal : board.deal(), analysis));
            }
            boards.saveDetails(updates);
            return updates.size();
        });
    }

    private BoardDto addBoard(UUID tournamentId, int number) {
        var board = new Board(number);
        int id = boards.save(BoardMapper.toDto(board));
        boards.addBoardToTournament(id, tournamentId);
        return BoardMapper.toDto(new Board(id, number, board.getDealer(), board.getVulnerable()));
    }
}
