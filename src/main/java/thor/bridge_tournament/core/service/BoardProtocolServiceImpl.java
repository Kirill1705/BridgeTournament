package thor.bridge_tournament.core.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import thor.bridge_tournament.core.domain.BoardEntryResults;
import thor.bridge_tournament.core.domain.CurrentTournamentManager;
import thor.bridge_tournament.core.domain.TournamentScoring;
import thor.bridge_tournament.core.domain.tournament.BoardCalculator;
import thor.bridge_tournament.core.domain.tournament.CountType;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.exception.BoardNotFoundException;
import thor.bridge_tournament.core.exception.ResourceNotFoundException;
import thor.bridge_tournament.core.exception.TournamentAccessException;
import thor.bridge_tournament.core.exception.TournamentNotFoundException;
import thor.bridge_tournament.core.exception.TournamentSelectionChangedException;
import thor.bridge_tournament.core.exception.DomainConflictException;
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.board.LastBoardEntryDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TeamBoardProtocolDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentProtocolDto;
import thor.bridge_tournament.core.port.dto.tournament_result.BoardViewDto;
import thor.bridge_tournament.core.port.dto.tournament_result.BoardViewDto.UnplayedBoard;
import thor.bridge_tournament.core.port.input.BoardProtocolService;
import thor.bridge_tournament.core.port.input.TournamentTeamService;
import thor.bridge_tournament.core.port.output.TransactionalManager;
import thor.bridge_tournament.core.port.output.repository.BoardEntryRepository;
import thor.bridge_tournament.core.port.output.repository.BoardRepository;
import thor.bridge_tournament.core.port.output.repository.TournamentNodeRepository;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@RequiredArgsConstructor
@Slf4j
public class BoardProtocolServiceImpl implements BoardProtocolService {
    private final CurrentTournamentManager current;
    private final BoardRepository boards;
    private final BoardEntryRepository entries;
    private final TournamentNodeRepository nodes;
    private final TransactionalManager transactions;
    private final TournamentScoring scoring;
    private final TournamentTeamService teams;

    @Override
    public BoardViewDto viewAsCurrentRole(UUID userId, int board, boolean byId, UnplayedBoard acknowledged) {
        return transactions.executeTransactional(() -> {
            UUID directorTournamentId = userId == null ? null : currentDirectorTournament(userId).orElse(null);
            if (acknowledged != null && !acknowledged.tournamentId().equals(directorTournamentId)) {
                throw new TournamentSelectionChangedException(acknowledged.tournamentId(), directorTournamentId);
            }
            if (directorTournamentId != null && (!byId || boards.getTournamentIds(board).contains(directorTournamentId))) {
                TournamentDto tournament = directorTournament(userId, directorTournamentId);
                BoardDto selected = byId ? boardById(board) : getTournamentBoard(directorTournamentId, board);
                UnplayedBoard target = new UnplayedBoard(directorTournamentId, selected.id(), selected.number());
                if (acknowledged != null && !acknowledged.equals(target)) throw changedBoard();
                if (acknowledged == null && current.getTournamentRepository().getAllPlayerIds(directorTournamentId).contains(userId)
                        && !hasRecordedResult(userId, selected, directorTournamentId)) {
                    log.info("board_protocol_warning actor_id={} tournament_id={} board_id={} board_number={}",
                            userId, directorTournamentId, selected.id(), selected.number());
                    return new BoardViewDto(null, target);
                }
                String lookup = acknowledged != null ? "director_after_warning" : byId ? "director_by_id" : "director_by_number";
                return new BoardViewDto(tournamentProtocol(userId, selected, tournament, lookup), null);
            }
            if (acknowledged != null) throw changedBoard();
            return new BoardViewDto(byId ? getByIdAsPlayer(userId, board) : getByNumber(userId, board), null);
        });
    }

    private static DomainConflictException changedBoard() {
        return new DomainConflictException("Сдача изменилась. Откройте /boards заново.");
    }

    @Override
    public TournamentProtocolDto getById(UUID userId, int boardId) {
        return protocolById(userId, boardId, null, false);
    }

    @Override
    public TournamentProtocolDto getById(UUID userId, int boardId, UUID tournamentId) {
        return protocolById(userId, boardId, tournamentId, false);
    }

    @Override
    public TournamentProtocolDto getByIdAsPlayer(UUID userId, int boardId) {
        return protocolById(userId, boardId, null, true);
    }

    private TournamentProtocolDto protocolById(UUID userId, int boardId, UUID tournamentId, boolean playerOnly) {
        return transactions.executeTransactional(() -> {
            BoardDto board = boardById(boardId);
            List<TournamentDto> tournaments = linkedTournaments(board);
            checkAccess(userId, board, tournaments);
            if (tournamentId != null) {
                current.getSelected(userId, tournamentId, false);
                return tournamentProtocol(userId, board, linkedTournament(tournaments, tournamentId), "selected");
            }
            if (tournaments.isEmpty()) return standaloneProtocol(userId, board);
            if (playerOnly) {
                TournamentDto selected = currentPlayerTournament(userId)
                        .map(id -> linkedTournament(tournaments, id)).orElse(tournaments.getFirst());
                return tournamentProtocol(userId, board, selected, "player_by_id");
            }
            return tournamentProtocol(userId, board, preferredTournament(userId, tournaments), "by_id");
        });
    }

    private TournamentDto linkedTournament(List<TournamentDto> tournaments, UUID tournamentId) {
        return tournaments.stream().filter(tournament -> tournament.id().equals(tournamentId))
                .findFirst().orElseThrow(() -> new ResourceNotFoundException("Сдача не относится к выбранному турниру."));
    }

    @Override
    public TournamentProtocolDto getByNumber(UUID userId, int boardNumber) {
        return transactions.executeTransactional(() -> {
            UUID tournamentId = currentPlayerTournament(userId)
                    .orElseThrow(() -> new TournamentNotFoundException(userId, TournamentNotFoundException.Role.PLAYER));
            BoardDto board = getTournamentBoard(tournamentId, boardNumber);
            List<TournamentDto> tournaments = linkedTournaments(board);
            checkAccess(userId, board, tournaments);
            TournamentDto tournament = tournaments.stream().filter(linked -> linked.id().equals(tournamentId))
                    .findFirst().orElseThrow(() -> new BoardNotFoundException(boardNumber));
            return tournamentProtocol(userId, board, tournament, "player_by_number");
        });
    }

    @Override
    public TournamentProtocolDto getByNumberAsDirector(UUID userId, int boardNumber) {
        return transactions.executeTransactional(() -> {
            UUID tournamentId = currentDirectorTournament(userId)
                    .orElseThrow(() -> new TournamentNotFoundException(userId, TournamentNotFoundException.Role.DIRECTOR));
            TournamentDto tournament = directorTournament(userId, tournamentId);
            return tournamentProtocol(userId, getTournamentBoard(tournamentId, boardNumber), tournament, "director_by_number");
        });
    }

    private TournamentDto directorTournament(UUID userId, UUID tournamentId) {
        TournamentDto tournament = current.getTournamentRepository().getById(tournamentId);
        if (!tournament.tds().contains(userId)) {
            throw new TournamentAccessException(tournamentId, TournamentAccessException.Reason.DIRECTOR_REQUIRED);
        }
        return tournament;
    }

    private BoardDto boardById(int boardId) {
        return boards.getById(boardId).orElseThrow(() ->
                new ResourceNotFoundException("Сдача с внутренним ID " + boardId + " не найдена."));
    }

    private BoardDto getTournamentBoard(UUID tournamentId, int boardNumber) {
        return boards.findByTournament(tournamentId, boardNumber).orElseThrow(() -> new BoardNotFoundException(boardNumber));
    }

    private Optional<UUID> currentPlayerTournament(UUID userId) {
        return userId == null ? Optional.empty() : current.getCurrentTournamentRepository().getTournamentIdByPlayer(userId);
    }

    private Optional<UUID> currentDirectorTournament(UUID userId) {
        return current.getCurrentTournamentRepository().getTournamentIdByTd(userId);
    }

    private List<TournamentDto> linkedTournaments(BoardDto board) {
        return boards.getTournamentIds(board.id()).stream().map(current.getTournamentRepository()::getById).toList();
    }

    private void checkAccess(UUID userId, BoardDto board, List<TournamentDto> tournaments) {
        if (userId == null) return;
        for (TournamentDto tournament : tournaments) {
            if (tournament.status() == TournamentStatus.FINISHED
                    || !current.getTournamentRepository().getAllPlayerIds(tournament.id()).contains(userId)) continue;
            if (!hasRecordedResult(userId, board, tournament.id())) {
                throw new TournamentAccessException(tournament.id(), TournamentAccessException.Reason.BOARD_NOT_PLAYED);
            }
        }
    }

    private boolean hasRecordedResult(UUID userId, BoardDto board, UUID tournamentId) {
        return nodes.findNode(userId, tournamentId, board.number())
                .flatMap(node -> entries.findByMeeting(node.id(), board.id())).isPresent();
    }

    private TournamentDto preferredTournament(UUID userId, List<TournamentDto> tournaments) {
        if (tournaments.size() == 1 || userId == null) return tournaments.getFirst();
        UUID playerTournament = currentPlayerTournament(userId).orElse(null);
        return tournaments.stream().filter(tournament -> tournament.id().equals(playerTournament)).findFirst()
                .orElseGet(() -> {
                    UUID directorTournament = current.getCurrentTournamentRepository().getTournamentIdByTd(userId).orElse(null);
                    return tournaments.stream().filter(tournament -> tournament.id().equals(directorTournament))
                            .findFirst().orElse(tournaments.getFirst());
                });
    }

    private TournamentProtocolDto tournamentProtocol(UUID userId, BoardDto board, TournamentDto tournament, String lookup) {
        CountType countType = CountType.valueOf(tournament.countType());
        List<BoardEntryDto> rows = entries.findByTournamentId(tournament.id()).stream()
                .filter(row -> row.board().id().equals(board.id())).toList();
        TournamentProtocolDto protocol = new TournamentProtocolDto(board,
                BoardEntryResults.calculateProtocol(rows, scoring.createCalculator(tournament.id(), countType)),
                countType.getFormatStandardName());
        log.info("board_protocol_viewed actor_id={} lookup={} tournament_id={} board_id={} board_number={} result_count={}",
                userId, lookup, tournament.id(), board.id(), board.number(), protocol.protocol().size());
        if (userId == null) {
            return protocol;
        }
        TeamBoardProtocolDto teamProtocol = teams.boardProtocols(tournament, protocol, Set.of(userId)).get(userId);
        return teamProtocol == null ? protocol
                : new TournamentProtocolDto(board, protocol.protocol(), protocol.countType(), teamProtocol);
    }

    private TournamentProtocolDto standaloneProtocol(UUID userId, BoardDto board) {
        List<BoardEntryDto> rows = entries.findByBoardId(board.id());
        Optional<LastBoardEntryDto> last = userId == null ? Optional.empty() : entries.findLastSubmission(userId)
                .filter(submission -> rows.stream().anyMatch(row -> row.id().equals(submission.entryId())));
        CountType countType = last.map(LastBoardEntryDto::countType).map(CountType::fromStandardName)
                .orElse(CountType.MEDIAN_IMPS);
        BoardCalculator calculator = countType.createCalculator(last.map(LastBoardEntryDto::impTrimFraction).orElse(0d));
        TournamentProtocolDto protocol = new TournamentProtocolDto(board, BoardEntryResults.calculateProtocol(rows, calculator),
                countType.getFormatStandardName());
        log.info("board_protocol_viewed actor_id={} lookup=standalone board_id={} board_number={} result_count={}",
                userId, board.id(), board.number(), protocol.protocol().size());
        return protocol;
    }
}
