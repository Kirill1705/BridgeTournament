package thor.bridge_tournament.core.service;

import lombok.AllArgsConstructor;
import thor.bridge_tournament.core.domain.BoardEntryManager;
import thor.bridge_tournament.core.domain.CurrentTournamentManager;
import thor.bridge_tournament.core.domain.board.Board;
import thor.bridge_tournament.core.domain.board.PairSide;
import thor.bridge_tournament.core.domain.tournament.Tournament;
import thor.bridge_tournament.core.domain.tournament.TournamentNode;
import thor.bridge_tournament.core.domain.tournament.BoardCalculator;
import thor.bridge_tournament.core.exception.BoardNotFoundException;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.exception.TournamentEntryConflictException;
import thor.bridge_tournament.core.mapping.BoardMapper;
import thor.bridge_tournament.core.mapping.TournamentMapper;
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentEntryConflictDto;
import thor.bridge_tournament.core.port.dto.board.PairBoardResult;
import thor.bridge_tournament.core.port.dto.board.RawBoardEntry;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.input.TournamentBoardEntryService;
import thor.bridge_tournament.core.port.output.TransactionalManager;
import thor.bridge_tournament.core.port.output.repository.TournamentNodeRepository;
import thor.bridge_tournament.core.port.output.repository.PairRepository;
import thor.bridge_tournament.core.port.output.repository.BoardRepository;

import java.util.UUID;
import java.util.List;
import java.util.stream.Stream;
import java.util.Optional;

@AllArgsConstructor
public class TournamentBoardEntryServiceImpl implements TournamentBoardEntryService {
    private final CurrentTournamentManager currentTournamentManager;
    private final TournamentNodeRepository tournamentNodeRepository;
    private final TransactionalManager transactionalManager;
    private final BoardEntryManager boardEntryManager;
    private final PairRepository pairRepository;

    @Override
    public PairBoardResult addTournamentBoardEntryForPlayer(UUID userId, int boardNumber, RawBoardEntry entry, UUID opponentId) {
        return addTournamentBoardEntryForPlayer(userId, boardNumber, entry, opponentId, null);
    }

    @Override
    public PairBoardResult addTournamentBoardEntryForPlayer(UUID userId, int boardNumber, RawBoardEntry entry,
                                                           UUID opponentId, PairSide pairSide) {
        return transactionalManager.executeTransactional(() -> {
            Tournament tournament = currentTournamentManager.getByPlayerId(userId);
            tournament.checkEntryAllowed();
            checkBoardNumber(boardNumber);
            tournament = lockTournament(tournament);
            BoardDto board;
            TournamentNode node;
            if (tournament.isWithMovement()) {
                if (opponentId != null || pairSide != null) {
                    throw new DomainValidationException("В турнире с движением соперник и стороны определяются расписанием");
                }
                board = boardEntryManager.getBoardRepository().findByTournament(tournament.getUuid(), boardNumber)
                        .orElseThrow(() -> new BoardNotFoundException(boardNumber));
                node = tournamentNodeRepository.findNode(userId, tournament.getUuid(), boardNumber)
                        .orElseThrow(() -> new DomainValidationException("Этой сдачи нет в расписании вашей пары"));
            } else {
                if (opponentId == null || pairSide == null) {
                    throw new DomainValidationException("Для турнира без движения необходимо выбрать соперника и сторону своей пары NS/EW");
                }
                node = planMeeting(tournament, boardNumber, userId, opponentId, pairSide);
                board = findOrCreateBoard(tournament, boardNumber);
                if (node.id() == null) {
                    node = tournamentNodeRepository.saveNode(node);
                }
            }
            tournamentNodeRepository.lock(node.id());
            Optional<BoardEntryDto> written = boardEntryManager.getBoardEntryRepository().findByMeeting(node.id(), board.id());
            if (written.isPresent() && !written.get().writer().id().equals(userId)) {
                throw new DomainValidationException("Результат этой сдачи уже записан другим игроком или судьёй");
            }
            return saveTournamentEntry(tournament, node, board, userId, written.map(record -> record.id()).orElse(null), entry, true);
        });
    }

    @Override
    public PairBoardResult addTournamentBoardEntryByTd(UUID tdId, int boardNumber, RawBoardEntry entry,
                                                      UUID firstPairPlayerId, UUID secondPairPlayerId) {
        return addTournamentBoardEntryByTd(tdId, boardNumber, entry, firstPairPlayerId, secondPairPlayerId, List.of());
    }

    @Override
    public PairBoardResult addTournamentBoardEntryByTd(UUID tdId, int boardNumber, RawBoardEntry entry,
                                                      UUID firstPairPlayerId, UUID secondPairPlayerId,
                                                      List<TournamentEntryConflictDto> confirmedConflicts) {
        List<TournamentEntryConflictDto> confirmed = List.copyOf(confirmedConflicts);
        return transactionalManager.executeTransactional(() -> {
            Tournament tournament = currentTournamentManager.getByTd(tdId);
            if (!tournament.getTds().contains(tdId)) {
                throw new DomainValidationException("Вводить результаты за другие пары может только судья турнира");
            }
            tournament.checkEntryAllowed();
            checkBoardNumber(boardNumber);
            tournament = lockTournament(tournament);
            if (!tournament.getTds().contains(tdId)) {
                throw new DomainValidationException("Вводить результаты за другие пары может только судья турнира");
            }
            BoardDto board;
            TournamentNode node;
            if (tournament.isWithMovement()) {
                if (!confirmed.isEmpty()) {
                    throw new DomainValidationException("Заменять встречи турнира с движением нельзя");
                }
                board = boardEntryManager.getBoardRepository().findByTournament(tournament.getUuid(), boardNumber)
                        .orElseThrow(() -> new BoardNotFoundException(boardNumber));
                node = tournamentNodeRepository.findNode(firstPairPlayerId, tournament.getUuid(), boardNumber)
                        .orElseThrow(() -> new DomainValidationException("Указанной встречи нет в расписании турнира"));
            } else {
                if (!tournament.getTds().contains(tdId)) {
                    throw new DomainValidationException("Вводить результаты за другие пары может только судья турнира");
                }
                // The first selected pair is NS only for a newly created free meeting.
                node = planDirectorMeeting(tournament, boardNumber, firstPairPlayerId, secondPairPlayerId, confirmed);
                board = findOrCreateBoard(tournament, boardNumber);
                if (node.id() == null) {
                    node = tournamentNodeRepository.saveNode(node);
                }
            }
            if (!(contains(node.ns(), firstPairPlayerId) && contains(node.ew(), secondPairPlayerId)
                    || contains(node.ew(), firstPairPlayerId) && contains(node.ns(), secondPairPlayerId))) {
                throw new DomainValidationException("Указанные игроки должны представлять две пары одной встречи на этой сдаче");
            }
            tournamentNodeRepository.lock(node.id());
            Optional<BoardEntryDto> written = boardEntryManager.getBoardEntryRepository().findByMeeting(node.id(), board.id());
            return saveTournamentEntry(tournament, node, board, tdId, written.map(record -> record.id()).orElse(null), entry, false);
        });
    }

    private TournamentNode planDirectorMeeting(Tournament tournament, int boardNumber, UUID firstPlayerId,
                                               UUID secondPlayerId, List<TournamentEntryConflictDto> confirmed) {
        List<PairDto> pairs = pairRepository.filterByIds(currentTournamentManager.getTournamentRepository().getAllPairs(tournament.getUuid()));
        PairDto firstPair = findPair(pairs, firstPlayerId);
        PairDto secondPair = findPair(pairs, secondPlayerId);
        if (firstPair.id().equals(secondPair.id())) {
            throw new DomainValidationException("Соперник должен представлять другую пару этого турнира");
        }
        Optional<TournamentNode> first = tournamentNodeRepository.findNode(firstPlayerId, tournament.getUuid(), boardNumber);
        Optional<TournamentNode> second = tournamentNodeRepository.findNode(secondPlayerId, tournament.getUuid(), boardNumber);
        List<TournamentNode> meetings = Stream.concat(first.stream(), second.stream()).distinct().toList();
        List<TournamentNode> conflicting = meetings.stream().filter(node -> !samePairs(node, firstPair, secondPair)).toList();
        if (!conflicting.isEmpty()) {
            Optional<BoardDto> board = boardEntryManager.getBoardRepository().findByTournament(tournament.getUuid(), boardNumber);
            List<TournamentEntryConflictDto> conflicts = conflicting.stream().map(node -> new TournamentEntryConflictDto(node.id(), node.ns(), node.ew(),
                    board.flatMap(value -> boardEntryManager.getBoardEntryRepository().findByMeeting(node.id(), value.id())).orElse(null))).toList();
            if (!conflicts.equals(confirmed)) {
                throw new TournamentEntryConflictException(boardNumber, conflicts);
            }
            for (TournamentEntryConflictDto conflict : conflicts) {
                if (conflict.entry() != null) {
                    boardEntryManager.getBoardEntryRepository().softDelete(conflict.entry().id());
                }
                tournamentNodeRepository.removeBoard(conflict.meetingId(), boardNumber);
            }
        } else if (!confirmed.isEmpty()) {
            throw new DomainValidationException("Состав встреч изменился. Начните судейский ввод заново: прежнее подтверждение больше не действует.");
        }
        return meetings.stream().filter(node -> samePairs(node, firstPair, secondPair)).findFirst()
                .orElseGet(() -> new TournamentNode(null, tournament.getUuid(), 0, 0, List.of(boardNumber), firstPair, secondPair));
    }

    private boolean samePairs(TournamentNode node, PairDto first, PairDto second) {
        return node.ns().id().equals(first.id()) && node.ew().id().equals(second.id())
                || node.ns().id().equals(second.id()) && node.ew().id().equals(first.id());
    }

    private boolean contains(PairDto pair, UUID playerId) {
        return pair != null && (pair.firstPlayer().id().equals(playerId) || pair.secondPlayer().id().equals(playerId));
    }

    private void checkBoardNumber(int number) {
        if (number <= 0) {
            throw new DomainValidationException("Номер сдачи должен быть положительным");
        }
    }

    private Tournament lockTournament(Tournament tournament) {
        // Serialize board/meeting creation and read the status again after taking the lock.
        Tournament locked = TournamentMapper.fromDto(currentTournamentManager.getTournamentRepository().getByIdForUpdate(tournament.getUuid()));
        locked.checkEntryAllowed();
        return locked;
    }

    private TournamentNode planMeeting(Tournament tournament, int boardNumber, UUID firstPlayerId,
                                       UUID opponentId, PairSide side) {
        List<PairDto> pairs = pairRepository.filterByIds(currentTournamentManager.getTournamentRepository().getAllPairs(tournament.getUuid()));
        PairDto ownPair = findPair(pairs, firstPlayerId);
        PairDto opponents = findPair(pairs, opponentId);
        if (ownPair.id().equals(opponents.id())) {
            throw new DomainValidationException("Соперник должен представлять другую пару этого турнира");
        }
        Optional<TournamentNode> existing = tournamentNodeRepository.findNode(firstPlayerId, tournament.getUuid(), boardNumber);
        if (existing.isPresent()) {
            TournamentNode node = existing.get();
            if (!contains(node.ns(), opponentId) && !contains(node.ew(), opponentId)) {
                throw new DomainValidationException("На этой сдаче ваша пара уже играет с другими соперниками");
            }
            if (side != null && (side == PairSide.NS) != contains(node.ns(), firstPlayerId)) {
                throw new DomainValidationException("Стороны уже записанной встречи менять нельзя. Выберите прежнюю сторону пары.");
            }
            return node;
        }
        if (tournamentNodeRepository.findNode(opponentId, tournament.getUuid(), boardNumber).isPresent()) {
            throw new DomainValidationException("Пара соперников уже играет эту сдачу в другой встрече");
        }
        // A free meeting has no scheduled round or table; zero marks both as unspecified.
        return new TournamentNode(null, tournament.getUuid(), 0, 0, List.of(boardNumber),
                side == PairSide.EW ? opponents : ownPair, side == PairSide.EW ? ownPair : opponents);
    }

    private PairDto findPair(List<PairDto> pairs, UUID playerId) {
        return pairs.stream().filter(pair -> contains(pair, playerId)).findFirst()
                .orElseThrow(() -> new DomainValidationException("Оба игрока должны состоять в разных парах текущего турнира"));
    }

    private BoardDto findOrCreateBoard(Tournament tournament, int boardNumber) {
        BoardRepository repository = boardEntryManager.getBoardRepository();
        return repository.findByTournament(tournament.getUuid(), boardNumber).orElseGet(() -> {
            BoardDto board = BoardMapper.toDto(new Board(boardNumber));
            int id = repository.save(board);
            repository.addBoardToTournament(id, tournament.getUuid());
            return new BoardDto(id, board.number(), board.dealer(), board.vulnerable());
        });
    }

    private PairBoardResult saveTournamentEntry(Tournament tournament, TournamentNode node, BoardDto board,
                                                UUID writerId, UUID entryId, RawBoardEntry entry, boolean allowConfirmation) {
        BoardCalculator calculator = boardEntryManager.getTournamentScoring().createCalculator(tournament);
        PairBoardResult result = boardEntryManager.saveBoardEntry(writerId, board.id(), entryId, entry, calculator,
                node.ns(), node.ew(), tournament.getCountType().getFormatStandardName(), allowConfirmation);
        tournamentNodeRepository.addEntry(node.id(), result.entryId());
        return boardEntryManager.finishTournamentEntry(tournament, result, calculator);
    }
}
