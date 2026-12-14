package thor.bridge_tournament.core.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import thor.bridge_tournament.core.domain.CurrentTournamentManager;
import thor.bridge_tournament.core.domain.BoardAccess;
import thor.bridge_tournament.core.domain.board.Board;
import thor.bridge_tournament.core.domain.board.Deal;
import thor.bridge_tournament.core.domain.board.Direction;
import thor.bridge_tournament.core.domain.card.Hand;
import thor.bridge_tournament.core.domain.tournament.Tournament;
import thor.bridge_tournament.core.exception.BoardDealStateException;
import thor.bridge_tournament.core.exception.BoardNotFoundException;
import thor.bridge_tournament.core.exception.DomainConflictException;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.exception.HandConflictConfirmationRequiredException;
import thor.bridge_tournament.core.exception.HandOverwriteConfirmationRequiredException;
import thor.bridge_tournament.core.exception.TournamentNotFoundException;
import thor.bridge_tournament.core.exception.TournamentSelectionChangedException;
import thor.bridge_tournament.core.exception.TournamentStateException;
import thor.bridge_tournament.core.mapping.BoardMapper;
import thor.bridge_tournament.core.mapping.TournamentMapper;
import thor.bridge_tournament.core.mapping.DealMapper;
import thor.bridge_tournament.core.mapping.DoubleDummyMapper;
import thor.bridge_tournament.core.port.input.BoardDealService;
import thor.bridge_tournament.core.port.dto.board.BoardDetailsDto;
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.board.BoardHandConflictDto;
import thor.bridge_tournament.core.port.dto.board.BoardHandContextDto;
import thor.bridge_tournament.core.port.dto.board.BoardHandResultDto;
import thor.bridge_tournament.core.port.dto.board.DealDto;
import thor.bridge_tournament.core.port.dto.board.DoubleDummyDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentChoiceDto;
import thor.bridge_tournament.core.port.output.PbnReader;
import thor.bridge_tournament.core.port.output.BoardAnalysisCalculator;
import thor.bridge_tournament.core.port.output.TransactionalManager;
import thor.bridge_tournament.core.port.output.repository.BoardRepository;
import thor.bridge_tournament.core.port.output.repository.BoardRepository.TournamentBoardDetails;
import thor.bridge_tournament.core.port.output.repository.CurrentTournamentRepository;
import thor.bridge_tournament.core.service.access.OperationLogContext;

import java.util.HashMap;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.UUID;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.Map;
import java.util.Set;
import java.util.Optional;
import java.util.List;

@RequiredArgsConstructor
@Slf4j
public class BoardDealServiceImpl implements BoardDealService {
    private static final String CHOOSE_DIRECTION_MESSAGE = "Выберите сторону руки: N, E, S или W.";
    private final CurrentTournamentManager current;
    private final BoardRepository boards;
    private final PbnReader reader;
    private final TransactionalManager transactions;
    private final BoardAnalysisCalculator calculations;
    private final BoardAccess access;

    @Override
    public BoardHandContextDto getHandContext(UUID userId) {
        return access.getContext(userId);
    }

    @Override
    public List<TournamentChoiceDto> getTournamentChoices(UUID userId) {
        return current.getChoices(userId);
    }

    @Override
    public String getHandForEntry(UUID userId, UUID tournamentId, int boardNumber, Direction direction) {
        checkHandInput(boardNumber, direction);
        Tournament tournament = handTournament(userId, tournamentId, false);
        Optional<BoardDto> board = boards.findByTournament(tournamentId, boardNumber);
        String previousHand = board.map(BoardDto::deal).map(deal -> deal.hands().get(direction.name())).orElse(null);
        checkHandOverwriteAllowed(tournament, previousHand != null);
        return previousHand;
    }

    @Override
    public String getHandForEntry(UUID userId, int boardId, Direction direction) {
        if (direction == null) throw new DomainValidationException(CHOOSE_DIRECTION_MESSAGE);
        BoardAccess.Target target = access.getById(userId, boardId, false);
        String previous = target.board().deal() == null ? null : target.board().deal().hands().get(direction.name());
        for (Tournament tournament : target.tournaments()) {
            tournament.checkHandCanBeEntered(userId);
            checkHandOverwriteAllowed(tournament, previous != null);
        }
        return previous;
    }

    @Override
    public boolean setHand(UUID userId, UUID tournamentId, int boardNumber, Direction direction,
                                     String value, String confirmedPreviousHand) {
        checkHandInput(boardNumber, direction);
        Hand hand = Hand.fromPbn(value == null ? null : value.strip());
        return transactions.executeTransactional(() -> {
            Tournament tournament = handTournament(userId, tournamentId, true);
            BoardDto board = boards.findByTournamentForUpdate(tournamentId, boardNumber)
                    .orElseGet(() -> addBoard(tournamentId, boardNumber));
            return saveHand(userId, tournamentId, board, List.of(tournament), direction, hand, confirmedPreviousHand, null);
        });
    }

    @Override
    public boolean setHand(UUID userId, int boardId, Direction direction, String value, String confirmedPreviousHand) {
        if (direction == null) throw new DomainValidationException(CHOOSE_DIRECTION_MESSAGE);
        Hand hand = Hand.fromPbn(value == null ? null : value.strip());
        return transactions.executeTransactional(() -> {
            BoardAccess.Target target = access.getById(userId, boardId, true);
            return saveHand(userId, target.tournamentId(), target.board(), target.tournaments(), direction, hand, confirmedPreviousHand, null);
        });
    }

    @Override
    public void resolveHandConflict(UUID userId, UUID tournamentId, int boardNumber, Direction direction, String value,
                                    String confirmedPreviousHand, BoardHandConflictDto.Confirmation confirmation) {
        checkHandInput(boardNumber, direction);
        Hand hand = Hand.fromPbn(value == null ? null : value.strip());
        Objects.requireNonNull(confirmation);
        transactions.executeTransactional(() -> {
            BoardAccess.Target target = existingTarget(userId, tournamentId, boardNumber);
            saveHand(userId, tournamentId, target.board(), target.tournaments(), direction, hand, confirmedPreviousHand, confirmation);
        });
    }

    @Override
    public void resolveHandConflict(UUID userId, int boardId, Direction direction, String value, String confirmedPreviousHand,
                                    BoardHandConflictDto.Confirmation confirmation) {
        if (direction == null) throw new DomainValidationException(CHOOSE_DIRECTION_MESSAGE);
        Hand hand = Hand.fromPbn(value == null ? null : value.strip());
        Objects.requireNonNull(confirmation);
        transactions.executeTransactional(() -> {
            BoardAccess.Target target = access.getById(userId, boardId, true);
            saveHand(userId, target.tournamentId(), target.board(), target.tournaments(), direction, hand, confirmedPreviousHand, confirmation);
        });
    }

    private boolean saveHand(UUID userId, UUID tournamentId, BoardDto board, List<Tournament> tournaments,
                          Direction direction, Hand hand, String confirmedPreviousHand, BoardHandConflictDto.Confirmation confirmation) {
        Deal previous = DealMapper.fromDto(board.deal());
        Hand previousHand = previous == null ? null : previous.hands().get(direction);
        for (Tournament tournament : tournaments) {
            tournament.checkHandCanBeEntered(userId);
            checkHandOverwriteAllowed(tournament, previousHand != null);
        }
        if (previousHand != null && !previousHand.toPbn().equals(confirmedPreviousHand)) {
            throw new HandOverwriteConfirmationRequiredException(previousHand.toPbn());
        }
        Set<Direction> conflicts = previous == null ? Set.of() : previous.conflictingHands(direction, hand);
        if (!conflicts.isEmpty()) {
            checkDealClearAllowed(tournaments);
            BoardHandConflictDto currentConflict = new BoardHandConflictDto(board.id(), board.deal(), conflicts);
            if (confirmation == null || !currentConflict.equals(confirmation.conflict())) {
                throw new HandConflictConfirmationRequiredException(currentConflict);
            }
        } else if (confirmation != null) {
            throw new BoardDealStateException(board.id(), BoardDealStateException.Reason.DEAL_CHANGED);
        }
        Map<Direction, Hand> updated = new EnumMap<>(Direction.class);
        if (previous != null && (confirmation == null || confirmation.resolution() != BoardHandConflictDto.Resolution.CLEAR_ALL)) {
            updated.putAll(previous.hands());
            conflicts.forEach(updated::remove);
        }
        updated.put(direction, hand);
        Deal entered = new Deal(updated);
        Deal completed = confirmation == null ? entered.completeMissingHand() : entered;
        boolean replaced = previousHand != null && !previousHand.equals(hand);
        saveDeal(tournamentId, board, completed, replaced || confirmation != null ? null : board.doubleDummy());
        return completed.hands().size() > entered.hands().size();
    }

    @Override
    public void clearDealByNumber(UUID userId, int boardNumber) {
        new Board(boardNumber);
        transactions.executeTransactional(() -> {
            UUID tournamentId = access.getContext(userId).tournamentId();
            if (tournamentId == null) throw new TournamentNotFoundException(userId);
            clearDeal(existingTarget(userId, tournamentId, boardNumber));
        });
    }

    @Override
    public void clearDealById(UUID userId, int boardId) {
        transactions.executeTransactional(() -> clearDeal(access.getById(userId, boardId, true)));
    }

    @Override
    public DealClear prepareDealClear(UUID userId, int board, boolean byId) {
        return transactions.executeTransactional(() -> {
            UUID tournamentId = byId ? null : access.getContext(userId).tournamentId();
            if (!byId && tournamentId == null) throw new TournamentNotFoundException(userId);
            int boardId = byId ? board : boards.findIdByTournament(tournamentId, board)
                    .orElseThrow(() -> new BoardNotFoundException(board));
            BoardAccess.Target target = access.getByIdForSharedClear(userId, boardId, false);
            checkDealClearAllowed(target.tournaments());
            return new DealClear(tournamentId, boardId, target.board().number(), tournamentIds(target));
        });
    }

    @Override
    public void clearDeal(UUID userId, DealClear confirmed) {
        transactions.executeTransactional(() -> {
            BoardAccess.Target target = access.getByIdForSharedClear(userId, confirmed.boardId(), true);
            if (confirmed.tournamentId() != null) {
                access.getCurrentTournament(userId, confirmed.tournamentId(), false);
                if (!confirmed.linkedTournamentIds().contains(confirmed.tournamentId())) {
                    throw new BoardDealStateException(confirmed.boardId(), BoardDealStateException.Reason.TOURNAMENT_LINKS_CHANGED);
                }
            }
            if (!tournamentIds(target).equals(confirmed.linkedTournamentIds()) || target.board().number() != confirmed.boardNumber()) {
                throw new BoardDealStateException(confirmed.boardId(), BoardDealStateException.Reason.TOURNAMENT_LINKS_CHANGED);
            }
            clearDeal(target);
            String operationId = MDC.get(OperationLogContext.ID);
            transactions.afterCommit(() -> log.info(
                    "board_deal_cleared operation_id={} actor_id={} board_id={} board_number={} linked_tournament_ids={}",
                    operationId, userId, confirmed.boardId(), confirmed.boardNumber(), confirmed.linkedTournamentIds()));
        });
    }

    private List<UUID> tournamentIds(BoardAccess.Target target) {
        return target.tournaments().stream().map(Tournament::getUuid).toList();
    }

    @Override
    public TournamentDealClear prepareTournamentDealClear(UUID directorId) {
        Tournament tournament = current.getByTd(directorId);
        tournament.checkDirector(directorId);
        checkDealClearAllowed(List.of(tournament));
        return new TournamentDealClear(tournament.getUuid(), tournament.getName(),
                sharedDeals(boards.getTournamentBoardDetails(tournament.getUuid())));
    }

    @Override
    public int clearTournamentDeals(UUID directorId, TournamentDealClear confirmed) {
        return transactions.executeTransactional(() -> {
            UUID tournamentId = confirmed.tournamentId();
            List<Tournament> tournaments = Stream.concat(Stream.of(tournamentId),
                            confirmed.sharedDeals().stream().flatMap(deal -> deal.otherTournamentIds().stream()))
                    .distinct().sorted(Comparator.comparing(UUID::toString))
                    .map(current.getTournamentRepository()::getByIdForUpdate).map(TournamentMapper::fromDto).toList();
            Tournament tournament = tournaments.stream().filter(candidate -> tournamentId.equals(candidate.getUuid())).findFirst().orElseThrow();
            tournament.checkDirector(directorId);
            CurrentTournamentRepository selections = current.getCurrentTournamentRepository();
            selections.lockSelection(directorId);
            UUID selectedId = selections.getTournamentIdByTd(directorId).orElse(null);
            if (!tournamentId.equals(selectedId)) throw new TournamentSelectionChangedException(tournamentId, selectedId);
            checkDealClearAllowed(tournaments);

            List<TournamentBoardDetails> targets = boards.lockTournamentBoardDetails(tournamentId);
            String operationId = MDC.get(OperationLogContext.ID);
            List<SharedDeal> shared = sharedDeals(targets);
            if (!shared.equals(confirmed.sharedDeals())) {
                throw new DomainConflictException("Список общих сдач изменился. Откройте массовую очистку заново.");
            }
            BoardDetailsDto empty = new BoardDetailsDto(null, null);
            Map<Integer, BoardDetailsDto> cleared = new HashMap<>();
            for (TournamentBoardDetails target : targets) cleared.put(target.boardId(), empty);
            boards.saveDetails(cleared);
            transactions.afterCommit(() -> log.info(
                    "tournament_deals_cleared operation_id={} actor_id={} tournament_id={} board_count={} board_ids={} board_numbers={} shared_deals={}",
                    operationId, directorId, tournamentId, cleared.size(),
                    targets.stream().map(TournamentBoardDetails::boardId).toList(),
                    targets.stream().map(TournamentBoardDetails::boardNumber).toList(), shared));
            return cleared.size();
        });
    }

    private List<SharedDeal> sharedDeals(List<TournamentBoardDetails> targets) {
        return targets.stream().filter(target -> !target.otherTournamentIds().isEmpty())
                .map(target -> new SharedDeal(target.boardId(), target.boardNumber(), target.otherTournamentIds())).toList();
    }

    @Override
    public void clearDealByNumber(UUID userId, UUID tournamentId, int boardNumber) {
        new Board(boardNumber);
        transactions.executeTransactional(() -> clearDeal(existingTarget(userId, tournamentId, boardNumber)));
    }

    private BoardAccess.Target existingTarget(UUID userId, UUID tournamentId, int boardNumber) {
        access.getCurrentTournament(userId, tournamentId, false);
        int boardId = boards.findIdByTournament(tournamentId, boardNumber)
                .orElseThrow(() -> new BoardNotFoundException(boardNumber));
        BoardAccess.Target target = access.getById(userId, boardId, true);
        if (target.board().number() != boardNumber || target.tournaments().stream().noneMatch(t -> t.getUuid().equals(tournamentId))) {
            throw new BoardNotFoundException(boardNumber);
        }
        return target;
    }

    private void clearDeal(BoardAccess.Target target) {
        checkDealClearAllowed(target.tournaments());
        BoardDto board = target.board();
        if (board.deal() != null || board.doubleDummy() != null) {
            boards.saveDetails(Map.of(board.id(), new BoardDetailsDto(null, null)));
        }
    }

    private void checkDealClearAllowed(List<Tournament> tournaments) {
        tournaments.stream().filter(tournament -> !tournament.canSetDeal(true)).findFirst().ifPresent(tournament -> {
            throw new TournamentStateException(tournament.getUuid(), tournament.getStatus(), TournamentStateException.Operation.CLEAR_DEAL);
        });
    }

    @Override
    public BoardHandResultDto restoreHand(UUID userId, UUID tournamentId, int boardNumber) {
        new Board(boardNumber);
        return transactions.executeTransactional(() -> {
            Tournament tournament = handTournament(userId, tournamentId, true);
            BoardDto board = boards.findByTournamentForUpdate(tournamentId, boardNumber)
                    .orElseThrow(() -> new BoardNotFoundException(boardNumber));
            return restoreHand(userId, tournamentId, board, List.of(tournament));
        });
    }

    @Override
    public BoardHandResultDto restoreHand(UUID userId, int boardId) {
        return transactions.executeTransactional(() -> {
            BoardAccess.Target target = access.getById(userId, boardId, true);
            return restoreHand(userId, target.tournamentId(), target.board(), target.tournaments());
        });
    }

    private BoardHandResultDto restoreHand(UUID userId, UUID tournamentId, BoardDto board, List<Tournament> tournaments) {
        tournaments.forEach(tournament -> tournament.checkHandCanBeEntered(userId));
        Deal previous = DealMapper.fromDto(board.deal());
        if (previous != null && previous.hands().size() == Direction.values().length) {
            throw new BoardDealStateException(board.id(), BoardDealStateException.Reason.ALL_HANDS_PRESENT);
        }
        if (previous == null || previous.hands().size() != 3) {
            throw new BoardDealStateException(board.id(), BoardDealStateException.Reason.THREE_HANDS_REQUIRED);
        }
        Deal completed = previous.completeMissingHand();
        Direction restored = completed.hands().keySet().stream()
                .filter(side -> !previous.hands().containsKey(side)).findFirst().orElseThrow();
        saveDeal(tournamentId, board, completed, board.doubleDummy());
        return new BoardHandResultDto(restored, completed.hands().get(restored).toPbn());
    }

    private void saveDeal(UUID tournamentId, BoardDto board, Deal deal, DoubleDummyDto doubleDummy) {
        var details = new BoardDetailsDto(DealMapper.toDto(deal), doubleDummy);
        boards.saveDetails(Map.of(board.id(), details));
        requestAnalysis(tournamentId, board, details);
    }

    private void checkHandInput(int boardNumber, Direction direction) {
        if (direction == null) throw new DomainValidationException(CHOOSE_DIRECTION_MESSAGE);
        new Board(boardNumber);
    }

    private Tournament handTournament(UUID userId, UUID tournamentId, boolean forUpdate) {
        Tournament tournament = access.getCurrentTournament(userId, tournamentId, forUpdate);
        tournament.checkHandCanBeEntered(userId);
        return tournament;
    }

    private void checkHandOverwriteAllowed(Tournament tournament, boolean hasHand) {
        if (!tournament.canSetDeal(hasHand)) {
            throw new TournamentStateException(tournament.getUuid(), tournament.getStatus(), TournamentStateException.Operation.OVERWRITE_HAND);
        }
    }

    @Override
    public int addPbn(UUID tdId, String pbn) {
        Map<Integer, BoardDetailsDto> deals = reader.read(pbn);
        return transactions.executeTransactional(() -> {
            Tournament tournament = TournamentMapper.fromDto(current.getTournamentRepository()
                    .getByIdForUpdate(current.getByTd(tdId).getUuid()));
            tournament.checkDirector(tdId);
            var tournamentBoards = new ArrayList<>(boards.getBoardsForTournament(tournament.getUuid()));
            Set<Integer> numbers = tournamentBoards.stream().map(BoardDto::number).collect(Collectors.toSet());
            for (int number : deals.keySet()) {
                if (!numbers.contains(number)) tournamentBoards.add(addBoard(tournament.getUuid(), number));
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
            for (BoardDto board : tournamentBoards) {
                BoardDetailsDto details = updates.get(board.id());
                if (details != null) requestAnalysis(tournament.getUuid(), board, details);
            }
            return updates.size();
        });
    }

    private BoardDto addBoard(UUID tournamentId, int number) {
        var board = new Board(number);
        int id = boards.save(BoardMapper.toDto(board));
        boards.addBoardToTournament(id, tournamentId);
        return BoardMapper.toDto(new Board(id, number, board.getDealer(), board.getVulnerable()));
    }

    private void requestAnalysis(UUID tournamentId, BoardDto board, BoardDetailsDto details) {
        if (details.deal() == null || details.deal().hands().size() != 4 || details.doubleDummy() != null) return;
        var saved = new BoardDto(board.id(), board.number(), board.dealer(), board.vulnerable(), details.deal(), null);
        transactions.afterCommit(() -> calculations.request(tournamentId, saved));
    }
}
