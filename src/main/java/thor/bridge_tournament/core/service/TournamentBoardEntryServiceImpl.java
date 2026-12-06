package thor.bridge_tournament.core.service;

import lombok.AllArgsConstructor;
import thor.bridge_tournament.core.domain.BoardEntryManager;
import thor.bridge_tournament.core.domain.CurrentTournamentManager;
import thor.bridge_tournament.core.domain.board.Board;
import thor.bridge_tournament.core.domain.board.PairSide;
import thor.bridge_tournament.core.domain.tournament.Tournament;
import thor.bridge_tournament.core.domain.tournament.TournamentNode;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.domain.tournament.BoardCalculator;
import thor.bridge_tournament.core.exception.BoardEntryStateException;
import thor.bridge_tournament.core.exception.BoardNotFoundException;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.exception.InvalidBoardNumberException;
import thor.bridge_tournament.core.exception.TournamentEntryConflictException;
import thor.bridge_tournament.core.exception.TournamentModeException;
import thor.bridge_tournament.core.exception.TournamentParticipationException;
import thor.bridge_tournament.core.exception.TournamentStateException;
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
import java.util.Set;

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
        return savePlayerEntry(userId, boardNumber, entry, opponentId, pairSide, false);
    }

    @Override
    public PairBoardResult addTournamentBoardEntryOutsideMovement(UUID userId, int boardNumber, RawBoardEntry entry,
                                                                  UUID opponentId, PairSide pairSide) {
        return savePlayerEntry(userId, boardNumber, entry, opponentId, pairSide, true);
    }

    private PairBoardResult savePlayerEntry(UUID userId, int boardNumber, RawBoardEntry entry,
                                          UUID opponentId, PairSide pairSide, boolean outsideMovement) {
        return transactionalManager.executeTransactional(() -> {
            Tournament tournament = lockTournament(currentTournamentManager.getByPlayerId(userId));
            tournament.checkEntryAllowed();
            if (outsideMovement) tournament.checkWithMovement();
            checkBoardNumber(boardNumber);
            Set<UUID> scheduled = tournament.isWithMovement() && !outsideMovement
                    ? tournamentNodeRepository.findScheduledPlayerIds(tournament.getUuid()) : Set.of();
            BoardDto board;
            TournamentNode node;
            if (scheduled.contains(userId)) {
                if (opponentId != null || pairSide != null) {
                    throw new DomainValidationException("В турнире с движением соперник и стороны определяются расписанием");
                }
                board = existingBoard(tournament, boardNumber);
                node = tournamentNodeRepository.findNode(userId, tournament.getUuid(), boardNumber).filter(meeting -> meeting.round() > 0)
                        .orElseThrow(() -> new BoardEntryStateException(BoardEntryStateException.Reason.NO_MEETING_IN_SCHEDULE));
            } else {
                if (opponentId == null || pairSide == null) {
                    throw new DomainValidationException("Для свободной встречи выберите соперника и сторону своей пары NS/EW.");
                }
                if (scheduled.contains(opponentId)) {
                    throw new DomainValidationException("Для встречи с парой из расписания используйте /addentryoutside.");
                }
                board = tournament.isWithMovement() ? existingBoard(tournament, boardNumber) : findOrCreateBoard(tournament, boardNumber);
                node = planMeeting(tournament, boardNumber, userId, opponentId, pairSide);
                if (node.id() == null) {
                    node = tournamentNodeRepository.saveNode(node);
                }
            }
            tournamentNodeRepository.lock(node.id());
            Optional<BoardEntryDto> written = boardEntryManager.getBoardEntryRepository().findByMeeting(node.id(), board.id());
            if (written.isPresent() && !written.get().writer().id().equals(userId)) {
                throw new BoardEntryStateException(BoardEntryStateException.Reason.ALREADY_WRITTEN);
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
            Tournament tournament = lockTournament(currentTournamentManager.getByTd(tdId));
            tournament.checkDirector(tdId);
            tournament.checkHasStarted();
            checkBoardNumber(boardNumber);
            if (tournament.getStatus() == TournamentStatus.FINISHED) {
                if (!confirmed.isEmpty()) throw correctionOnly(tournament);
                return correctFinishedEntry(tournament, boardNumber, entry, tdId, firstPairPlayerId, secondPairPlayerId);
            }
            BoardDto board;
            TournamentNode node;
            if (tournament.isWithMovement()) {
                if (!confirmed.isEmpty()) {
                    throw new TournamentModeException(tournament.getUuid(), TournamentModeException.Requirement.FREE_MOVEMENT);
                }
                board = existingBoard(tournament, boardNumber);
                node = tournamentNodeRepository.findNode(firstPairPlayerId, tournament.getUuid(), boardNumber)
                        .orElseThrow(() -> new BoardEntryStateException(BoardEntryStateException.Reason.NO_MEETING_IN_SCHEDULE));
            } else {
                // The first selected pair is NS only for a newly created free meeting.
                node = planDirectorMeeting(tournament, boardNumber, firstPairPlayerId, secondPairPlayerId, confirmed);
                board = findOrCreateBoard(tournament, boardNumber);
                if (node.id() == null) {
                    node = tournamentNodeRepository.saveNode(node);
                }
            }
            if (!sameMeetingPlayers(node, firstPairPlayerId, secondPairPlayerId)) {
                throw new BoardEntryStateException(BoardEntryStateException.Reason.OTHER_PARTICIPANTS_IN_MEETING);
            }
            tournamentNodeRepository.lock(node.id());
            Optional<BoardEntryDto> written = boardEntryManager.getBoardEntryRepository().findByMeeting(node.id(), board.id());
            return saveTournamentEntry(tournament, node, board, tdId, written.map(record -> record.id()).orElse(null), entry, false);
        });
    }

    private PairBoardResult correctFinishedEntry(Tournament tournament, int boardNumber, RawBoardEntry entry, UUID tdId,
                                                 UUID firstPlayer, UUID secondPlayer) {
        BoardDto board = boardEntryManager.getBoardRepository().findByTournament(tournament.getUuid(), boardNumber)
                .orElseThrow(() -> correctionOnly(tournament));
        TournamentNode node = tournamentNodeRepository.findNode(firstPlayer, tournament.getUuid(), boardNumber)
                .filter(meeting -> sameMeetingPlayers(meeting, firstPlayer, secondPlayer))
                .orElseThrow(() -> correctionOnly(tournament));
        tournamentNodeRepository.lock(node.id());
        UUID entryId = boardEntryManager.getBoardEntryRepository().findByMeeting(node.id(), board.id())
                .map(BoardEntryDto::id).orElseThrow(() -> correctionOnly(tournament));
        return saveTournamentEntry(tournament, node, board, tdId, entryId, entry, false);
    }

    private TournamentStateException correctionOnly(Tournament tournament) {
        return new TournamentStateException(tournament.getUuid(), tournament.getStatus(), TournamentStateException.Operation.CORRECT_EXISTING_RESULT);
    }

    private boolean sameMeetingPlayers(TournamentNode node, UUID firstPlayer, UUID secondPlayer) {
        return contains(node.ns(), firstPlayer) && contains(node.ew(), secondPlayer)
                || contains(node.ew(), firstPlayer) && contains(node.ns(), secondPlayer);
    }

    private TournamentNode planDirectorMeeting(Tournament tournament, int boardNumber, UUID firstPlayerId,
                                               UUID secondPlayerId, List<TournamentEntryConflictDto> confirmed) {
        List<PairDto> pairs = pairRepository.filterByIds(currentTournamentManager.getTournamentRepository().getAllPairs(tournament.getUuid()));
        PairDto firstPair = findPair(tournament.getUuid(), pairs, firstPlayerId);
        PairDto secondPair = findPair(tournament.getUuid(), pairs, secondPlayerId);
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
            throw new BoardEntryStateException(BoardEntryStateException.Reason.MEETING_CHANGED);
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
            throw new InvalidBoardNumberException(number);
        }
    }

    private Tournament lockTournament(Tournament tournament) {
        // Serialize board/meeting creation and read the status again after taking the lock.
        return TournamentMapper.fromDto(currentTournamentManager.getTournamentRepository().getByIdForUpdate(tournament.getUuid()));
    }

    private TournamentNode planMeeting(Tournament tournament, int boardNumber, UUID firstPlayerId,
                                       UUID opponentId, PairSide side) {
        List<PairDto> pairs = pairRepository.filterByIds(currentTournamentManager.getTournamentRepository().getAllPairs(tournament.getUuid()));
        PairDto ownPair = findPair(tournament.getUuid(), pairs, firstPlayerId);
        PairDto opponents = findPair(tournament.getUuid(), pairs, opponentId);
        if (ownPair.id().equals(opponents.id())) {
            throw new DomainValidationException("Соперник должен представлять другую пару этого турнира");
        }
        Optional<TournamentNode> existing = tournamentNodeRepository.findNode(firstPlayerId, tournament.getUuid(), boardNumber);
        if (existing.isPresent()) {
            TournamentNode node = existing.get();
            checkOutsideSchedule(node);
            if (!contains(node.ns(), opponentId) && !contains(node.ew(), opponentId)) {
                throw new BoardEntryStateException(BoardEntryStateException.Reason.PAIR_IN_ANOTHER_MEETING);
            }
            if (side != null && (side == PairSide.NS) != contains(node.ns(), firstPlayerId)) {
                throw new BoardEntryStateException(BoardEntryStateException.Reason.SIDE_ALREADY_ASSIGNED);
            }
            return node;
        }
        Optional<TournamentNode> opponentMeeting = tournamentNodeRepository.findNode(opponentId, tournament.getUuid(), boardNumber);
        if (opponentMeeting.isPresent()) {
            checkOutsideSchedule(opponentMeeting.get());
            throw new BoardEntryStateException(BoardEntryStateException.Reason.OPPONENTS_IN_ANOTHER_MEETING);
        }
        // A free meeting has no scheduled round or table; zero marks both as unspecified.
        return new TournamentNode(null, tournament.getUuid(), 0, 0, List.of(boardNumber),
                side == PairSide.EW ? opponents : ownPair, side == PairSide.EW ? ownPair : opponents);
    }

    private void checkOutsideSchedule(TournamentNode node) {
        if (node.round() > 0) throw new BoardEntryStateException(BoardEntryStateException.Reason.SCHEDULE_CONFLICT);
    }

    private BoardDto existingBoard(Tournament tournament, int boardNumber) {
        return boardEntryManager.getBoardRepository().findByTournament(tournament.getUuid(), boardNumber)
                .orElseThrow(() -> new BoardNotFoundException(boardNumber));
    }

    private PairDto findPair(UUID tournamentId, List<PairDto> pairs, UUID playerId) {
        return pairs.stream().filter(pair -> contains(pair, playerId)).findFirst()
                .orElseThrow(() -> new TournamentParticipationException(tournamentId, TournamentParticipationException.Reason.OPPONENTS_NOT_PAIRED));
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
