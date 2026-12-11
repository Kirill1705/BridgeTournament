package thor.bridge_tournament.core.service;

import lombok.RequiredArgsConstructor;
import thor.bridge_tournament.core.mapping.DoubleDummyMapper;
import thor.bridge_tournament.core.port.dto.board.BoardAnalysisRequestDto;
import thor.bridge_tournament.core.port.dto.board.BoardAnalysisOutcome;
import thor.bridge_tournament.core.port.dto.board.BoardDetailsDto;
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.board.DoubleDummyDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentDto;
import thor.bridge_tournament.core.port.input.BoardAnalysisService;
import thor.bridge_tournament.core.port.output.BoardResultSender;
import thor.bridge_tournament.core.port.output.TransactionalManager;
import thor.bridge_tournament.core.port.output.repository.BoardRepository;
import thor.bridge_tournament.core.port.output.repository.TournamentRepository;

import java.util.Map;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

@RequiredArgsConstructor
public class BoardAnalysisServiceImpl implements BoardAnalysisService {
    private static final String RETRY_MINIMAX = " Откройте /boards и выберите «Рассчитать минимакс».";
    private static final String CHANGED_DEAL_MESSAGE = "Расклад изменился или сдача удалена." + RETRY_MINIMAX;
    private final BoardRepository boards;
    private final TournamentRepository tournaments;
    private final BoardResultSender sender;
    private final TransactionalManager transactions;
    private final Consumer<BoardAnalysisOutcome> observer;

    @Override
    public void save(BoardAnalysisRequestDto request, DoubleDummyDto analysis) {
        Objects.requireNonNull(analysis, "Calculation returned no analysis");
        DoubleDummyDto validated = DoubleDummyMapper.toDto(DoubleDummyMapper.fromDto(analysis));
        transactions.executeTransactional(() -> {
            if (request.tournamentId() != null) tournaments.getByIdForUpdate(request.tournamentId());
            Optional<BoardDto> current = currentBoard(request, true);
            if (current.isEmpty() || !sameDeal(current.get(), request.board())) {
                completed(request, null, CHANGED_DEAL_MESSAGE);
                notifyRequester(request, CHANGED_DEAL_MESSAGE);
                return;
            }
            BoardDto board = current.get();
            if (request.requestedBy() == null && board.doubleDummy() != null) return;
            if (request.requestedBy() != null && !Objects.equals(board.doubleDummy(), request.board().doubleDummy())
                    && !Objects.equals(board.doubleDummy(), validated)) {
                completed(request, null, "Таблица взяток уже обновлена.");
                notifyRequester(request, "Таблица взяток уже обновлена." + RETRY_MINIMAX);
                return;
            }
            boards.saveDetails(Map.of(board.id(), new BoardDetailsDto(board.deal(), validated)));
            completed(request, validated, null);
            notifyRequester(request, "Минимакс сдачи №" + board.number() + " (ID " + board.id() + ") рассчитан и сохранён.");
        });
    }

    @Override
    public void reportFailure(BoardAnalysisRequestDto request, String reason) {
        transactions.executeTransactional(() -> {
            completed(request, null, reason);
            Optional<BoardDto> current = currentBoard(request, false);
            if (current.isEmpty() || !sameDeal(current.get(), request.board())) {
                notifyRequester(request, CHANGED_DEAL_MESSAGE);
                return;
            }
            if (request.requestedBy() == null && current.get().doubleDummy() != null) return;
            var recipients = new LinkedHashSet<UUID>();
            String tournamentName = "";
            if (request.tournamentId() != null) {
                TournamentDto tournament = tournaments.getById(request.tournamentId());
                recipients.addAll(tournament.tds());
                tournamentName = " в турнире «" + tournament.name() + "»";
            }
            if (request.requestedBy() != null) recipients.add(request.requestedBy());
            if (recipients.isEmpty()) return;
            String message = "Не удалось рассчитать взятки на открытых картах для сдачи " + request.board().number()
                    + tournamentName + ": " + reason + "\nID сдачи: " + request.board().id();
            transactions.afterCommit(() -> sender.sendMessage(recipients, message));
        });
    }

    private void completed(BoardAnalysisRequestDto request, DoubleDummyDto analysis, String failure) {
        if (request.jobId() != null) {
            transactions.afterCommit(() -> observer.accept(new BoardAnalysisOutcome(request.jobId(), analysis, failure)));
        }
    }

    private Optional<BoardDto> currentBoard(BoardAnalysisRequestDto request, boolean forUpdate) {
        if (request.tournamentId() == null) {
            return forUpdate ? boards.getByIdForUpdate(request.board().id()) : boards.getById(request.board().id());
        }
        return forUpdate ? boards.findByTournamentForUpdate(request.tournamentId(), request.board().number())
                : boards.findByTournament(request.tournamentId(), request.board().number());
    }

    private void notifyRequester(BoardAnalysisRequestDto request, String message) {
        if (request.requestedBy() != null) {
            transactions.afterCommit(() -> sender.sendMessage(List.of(request.requestedBy()), message));
        }
    }

    private boolean sameDeal(BoardDto current, BoardDto expected) {
        return Objects.equals(current.id(), expected.id()) && Objects.equals(current.deal(), expected.deal());
    }
}
