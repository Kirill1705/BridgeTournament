package thor.bridge_tournament.core.domain;

import lombok.AllArgsConstructor;
import lombok.Getter;
import thor.bridge_tournament.core.domain.board.Board;
import thor.bridge_tournament.core.domain.board.BoardEntry;
import thor.bridge_tournament.core.domain.board.BoardEntryStatus;
import thor.bridge_tournament.core.domain.tournament.BoardCalculator;
import thor.bridge_tournament.core.exception.BoardNotFoundException;
import thor.bridge_tournament.core.mapping.BoardEntryMapper;
import thor.bridge_tournament.core.mapping.BoardMapper;
import thor.bridge_tournament.core.mapping.TournamentMapper;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.board.PairBoardResult;
import thor.bridge_tournament.core.port.dto.board.RawBoardEntry;
import thor.bridge_tournament.core.port.dto.board.LastBoardEntryDto;
import thor.bridge_tournament.core.domain.tournament.MedianImpsCalculator;
import thor.bridge_tournament.core.domain.tournament.Tournament;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.output.repository.BoardEntryRepository;
import thor.bridge_tournament.core.port.output.repository.BoardRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.Set;

@AllArgsConstructor
@Getter
public class BoardEntryManager {
    private final CurrentTournamentManager currentTournamentManager;
    private final BoardEntryRepository boardEntryRepository;
    private final BoardRepository boardRepository;
    private final BoardEntryWorkflow workflow;
    private final TournamentScoring tournamentScoring;

    public PairBoardResult addBoardEntry(UUID userId, int boardId, RawBoardEntry entry, BoardCalculator calculator, PairDto ns, PairDto ew, String countType) {
        boardEntryRepository.lockStandalone(userId, boardId);
        UUID boardEntryId = boardEntryRepository.getEntryId(userId, boardId).orElse(null);
        PairBoardResult result = saveBoardEntry(userId, boardId, boardEntryId, entry, calculator, ns, ew, countType);
        workflow.afterSaved(result);
        return result;
    }

    public PairBoardResult saveBoardEntry(UUID userId, int boardId, UUID boardEntryId, RawBoardEntry entry,
                                         BoardCalculator calculator, PairDto ns, PairDto ew, String countType) {
        return saveBoardEntry(userId, boardId, boardEntryId, entry, calculator, ns, ew, countType, true);
    }

    public PairBoardResult saveBoardEntry(UUID userId, int boardId, UUID boardEntryId, RawBoardEntry entry,
                                         BoardCalculator calculator, PairDto ns, PairDto ew, String countType,
                                         boolean allowConfirmation) {
        UserDto player = currentTournamentManager.getUserRepository().getById(userId);
        Optional<BoardDto> boardDtoOpt = boardRepository.getById(boardId);
        if (boardDtoOpt.isEmpty()) {
            throw new BoardNotFoundException(boardId);
        }
        Board board = BoardMapper.fromDto(boardDtoOpt.get());
        int revision = boardEntryId == null ? 1 : boardEntryRepository.findByIdForUpdate(boardEntryId)
                .map(previous -> previous.revision() + 1).orElseThrow();
        Set<UUID> confirmers = allowConfirmation ? workflow.requiredConfirmers(userId, ns, ew) : Set.<UUID>of();
        BoardEntryStatus status = confirmers.isEmpty() ? BoardEntryStatus.APPROVED : BoardEntryStatus.DRAFT;
        BoardEntry boardEntry = BoardEntryMapper.fromDto(new BoardEntryDto(boardEntryId, BoardMapper.toDto(board), ns, ew, player,
                entry.contract(), entry.declarer(), entry.lead(), entry.result(), 0, status, revision));
        // Only new input is checked: historical entries must remain readable after a PBN import.
        if (allowConfirmation) boardEntry.validateLead();
        UUID newBoardEntryId = boardEntryRepository.save(BoardEntryMapper.toDto(boardEntry));
        var saved = new BoardEntryDto(newBoardEntryId, boardDtoOpt.get(), ns, ew, player, entry.contract(), entry.declarer(),
                entry.lead(), entry.result(), boardEntry.getPoints(), status, revision);
        List<BoardEntryDto> entries = status == BoardEntryStatus.DRAFT ? List.<BoardEntryDto>of() : boardEntryRepository.findByBoardId(boardId);
        PairBoardResult result = BoardEntryResults.calculate(saved, entries, calculator, countType);
        boardEntryRepository.recordSubmission(userId, new LastBoardEntryDto(newBoardEntryId, revision, countType,
                calculator instanceof MedianImpsCalculator imps ? imps.getThrowAway() : 0, !allowConfirmation));
        if (status == BoardEntryStatus.DRAFT) {
            workflow.afterDraftSaved(result, confirmers);
        }
        return result;
    }

    public PairBoardResult finishTournamentEntry(Tournament tournament, PairBoardResult result, BoardCalculator calculator) {
        List<BoardEntryDto> entries = result.status() == BoardEntryStatus.DRAFT ? List.<BoardEntryDto>of()
                : boardEntryRepository.findByTournamentId(tournament.getUuid()).stream()
                        .filter(record -> record.board().id().equals(result.entry().board().id())).toList();
        PairBoardResult calculated = BoardEntryResults.calculate(result.entry(), entries, calculator, result.countType());
        workflow.afterSaved(calculated, TournamentMapper.toDto(tournament));
        return calculated;
    }
}
