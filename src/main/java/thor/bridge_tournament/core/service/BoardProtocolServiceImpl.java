package thor.bridge_tournament.core.service;

import lombok.RequiredArgsConstructor;
import thor.bridge_tournament.core.domain.BoardEntryResults;
import thor.bridge_tournament.core.domain.CurrentTournamentManager;
import thor.bridge_tournament.core.domain.tournament.BoardCalculator;
import thor.bridge_tournament.core.domain.tournament.CountType;
import thor.bridge_tournament.core.domain.tournament.ImpTranslationScale;
import thor.bridge_tournament.core.domain.tournament.MedianImpsCalculator;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.exception.BoardNotFoundException;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.exception.TournamentNotFoundException;
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.board.LastBoardEntryDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentProtocolDto;
import thor.bridge_tournament.core.port.input.BoardProtocolService;
import thor.bridge_tournament.core.port.output.TransactionalManager;
import thor.bridge_tournament.core.port.output.repository.BoardEntryRepository;
import thor.bridge_tournament.core.port.output.repository.BoardRepository;
import thor.bridge_tournament.core.port.output.repository.TournamentNodeRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@RequiredArgsConstructor
public class BoardProtocolServiceImpl implements BoardProtocolService {
    private final CurrentTournamentManager current;
    private final BoardRepository boards;
    private final BoardEntryRepository entries;
    private final TournamentNodeRepository nodes;
    private final TransactionalManager transactions;

    @Override
    public TournamentProtocolDto getById(UUID userId, int boardId) {
        return transactions.executeTransactional(() -> {
            BoardDto board = boards.getById(boardId).orElseThrow(() ->
                    new DomainValidationException("Сдача с внутренним ID " + boardId + " не найдена."));
            List<TournamentDto> tournaments = linkedTournaments(board);
            checkAccess(userId, board, tournaments);
            if (tournaments.isEmpty()) return standaloneProtocol(userId, board);
            return tournamentProtocol(board, preferredTournament(userId, tournaments));
        });
    }

    @Override
    public TournamentProtocolDto getByNumber(UUID userId, int boardNumber) {
        return transactions.executeTransactional(() -> {
            UUID tournamentId = currentPlayerTournament(userId).orElseThrow(() -> new TournamentNotFoundException(userId));
            BoardDto board = boards.findByTournament(tournamentId, boardNumber)
                    .orElseThrow(() -> new BoardNotFoundException(boardNumber));
            List<TournamentDto> tournaments = linkedTournaments(board);
            checkAccess(userId, board, tournaments);
            TournamentDto tournament = tournaments.stream().filter(linked -> linked.id().equals(tournamentId))
                    .findFirst().orElseThrow(() -> new BoardNotFoundException(boardNumber));
            return tournamentProtocol(board, tournament);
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
                throw new DomainValidationException("Вы ещё не играли эту сдачу. Протокол будет доступен после игры или завершения турнира.");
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

    private TournamentProtocolDto tournamentProtocol(BoardDto board, TournamentDto tournament) {
        CountType countType = CountType.valueOf(tournament.countType());
        List<BoardEntryDto> rows = entries.findByTournamentId(tournament.id()).stream()
                .filter(row -> row.board().id().equals(board.id())).toList();
        return new TournamentProtocolDto(board, BoardEntryResults.calculateProtocol(rows, countType.createCalculator()),
                countType.getFormatStandardName());
    }

    private TournamentProtocolDto standaloneProtocol(UUID userId, BoardDto board) {
        List<BoardEntryDto> rows = entries.findByBoardId(board.id());
        Optional<LastBoardEntryDto> last = userId == null ? Optional.empty() : entries.findLastSubmission(userId)
                .filter(submission -> rows.stream().anyMatch(row -> row.id().equals(submission.entryId())));
        CountType countType = last.map(LastBoardEntryDto::countType).map(CountType::fromStandardName)
                .orElse(CountType.MEDIAN_IMPS);
        BoardCalculator calculator = countType == CountType.MP ? countType.createCalculator()
                : new MedianImpsCalculator(last.map(LastBoardEntryDto::impTrimFraction).orElse(0d), ImpTranslationScale.createDefault());
        return new TournamentProtocolDto(board, BoardEntryResults.calculateProtocol(rows, calculator), countType.getFormatStandardName());
    }
}
