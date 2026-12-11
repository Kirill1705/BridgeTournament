package thor.bridge_tournament.core.service;

import lombok.RequiredArgsConstructor;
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
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.board.LastBoardEntryDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentChoiceDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TeamBoardProtocolDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentProtocolDto;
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
public class BoardProtocolServiceImpl implements BoardProtocolService {
    private final CurrentTournamentManager current;
    private final BoardRepository boards;
    private final BoardEntryRepository entries;
    private final TournamentNodeRepository nodes;
    private final TransactionalManager transactions;
    private final TournamentScoring scoring;
    private final TournamentTeamService teams;

    @Override
    public TournamentProtocolDto getById(UUID userId, int boardId) {
        return protocolById(userId, boardId, null);
    }

    @Override
    public TournamentProtocolDto getById(UUID userId, int boardId, UUID tournamentId) {
        return protocolById(userId, boardId, tournamentId);
    }

    @Override
    public List<TournamentChoiceDto> getTournamentChoices(UUID userId, int boardId) {
        List<TournamentChoiceDto> choices = current.getChoices(userId);
        return !choices.isEmpty() && !boards.getTournamentIds(boardId).isEmpty() ? choices : List.of();
    }

    private TournamentProtocolDto protocolById(UUID userId, int boardId, UUID tournamentId) {
        return transactions.executeTransactional(() -> {
            BoardDto board = boards.getById(boardId).orElseThrow(() ->
                    new ResourceNotFoundException("Сдача с внутренним ID " + boardId + " не найдена."));
            List<TournamentDto> tournaments = linkedTournaments(board);
            checkAccess(userId, board, tournaments);
            if (tournamentId != null) {
                current.getSelected(userId, tournamentId, false);
                TournamentDto selected = tournaments.stream().filter(tournament -> tournament.id().equals(tournamentId))
                        .findFirst().orElseThrow(() -> new ResourceNotFoundException("Сдача не относится к выбранному турниру."));
                return tournamentProtocol(userId, board, selected);
            }
            if (tournaments.isEmpty()) return standaloneProtocol(userId, board);
            return tournamentProtocol(userId, board, preferredTournament(userId, tournaments));
        });
    }

    @Override
    public TournamentProtocolDto getByNumber(UUID userId, int boardNumber) {
        return protocolByNumber(userId, boardNumber, false);
    }

    @Override
    public TournamentProtocolDto getByNumberWithDirectorFallback(UUID userId, int boardNumber) {
        return protocolByNumber(userId, boardNumber, true);
    }

    private TournamentProtocolDto protocolByNumber(UUID userId, int boardNumber, boolean allowDirectorFallback) {
        return transactions.executeTransactional(() -> {
            UUID tournamentId = currentPlayerTournament(userId)
                    .or(() -> allowDirectorFallback && userId != null
                            ? current.getCurrentTournamentRepository().getTournamentIdByTd(userId) : Optional.empty())
                    .orElseThrow(() -> new TournamentNotFoundException(userId));
            BoardDto board = boards.findByTournament(tournamentId, boardNumber)
                    .orElseThrow(() -> new BoardNotFoundException(boardNumber));
            List<TournamentDto> tournaments = linkedTournaments(board);
            checkAccess(userId, board, tournaments);
            TournamentDto tournament = tournaments.stream().filter(linked -> linked.id().equals(tournamentId))
                    .findFirst().orElseThrow(() -> new BoardNotFoundException(boardNumber));
            return tournamentProtocol(userId, board, tournament);
        });
    }

    private Optional<UUID> currentPlayerTournament(UUID userId) {
        return userId == null ? Optional.empty() : current.getCurrentTournamentRepository().getTournamentIdByPlayer(userId);
    }

    private List<TournamentDto> linkedTournaments(BoardDto board) {
        return boards.getTournamentIds(board.id()).stream().map(current.getTournamentRepository()::getById).toList();
    }

    private void checkAccess(UUID userId, BoardDto board, List<TournamentDto> tournaments) {
        if (userId == null) return;
        for (TournamentDto tournament : tournaments) {
            if (tournament.status() == TournamentStatus.FINISHED
                    || !current.getTournamentRepository().getAllPlayerIds(tournament.id()).contains(userId)) continue;
            boolean played = nodes.findNode(userId, tournament.id(), board.number())
                    .flatMap(node -> entries.findByMeeting(node.id(), board.id())).isPresent();
            if (!played) {
                throw new TournamentAccessException(tournament.id(), TournamentAccessException.Reason.BOARD_NOT_PLAYED);
            }
        }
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

    private TournamentProtocolDto tournamentProtocol(UUID userId, BoardDto board, TournamentDto tournament) {
        CountType countType = CountType.valueOf(tournament.countType());
        List<BoardEntryDto> rows = entries.findByTournamentId(tournament.id()).stream()
                .filter(row -> row.board().id().equals(board.id())).toList();
        TournamentProtocolDto protocol = new TournamentProtocolDto(board,
                BoardEntryResults.calculateProtocol(rows, scoring.createCalculator(tournament.id(), countType)),
                countType.getFormatStandardName());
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
        return new TournamentProtocolDto(board, BoardEntryResults.calculateProtocol(rows, calculator), countType.getFormatStandardName());
    }
}
