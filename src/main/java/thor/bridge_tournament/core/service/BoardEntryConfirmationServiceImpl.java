package thor.bridge_tournament.core.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import thor.bridge_tournament.core.domain.BoardEntryResults;
import thor.bridge_tournament.core.domain.BoardEntryWorkflow;
import thor.bridge_tournament.core.domain.TournamentScoring;
import thor.bridge_tournament.core.domain.board.BoardEntryStatus;
import thor.bridge_tournament.core.domain.board.BoardEntry;
import thor.bridge_tournament.core.domain.tournament.Tournament;
import thor.bridge_tournament.core.exception.BoardEntryStateException;
import thor.bridge_tournament.core.exception.ResourceNotFoundException;
import thor.bridge_tournament.core.exception.TournamentAccessException;
import thor.bridge_tournament.core.mapping.BoardEntryMapper;
import thor.bridge_tournament.core.mapping.TournamentMapper;
import thor.bridge_tournament.core.port.dto.board.BoardEntryConfirmationOutcome;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.board.PairBoardResult;
import thor.bridge_tournament.core.port.input.BoardEntryConfirmationService;
import thor.bridge_tournament.core.port.output.TransactionalManager;
import thor.bridge_tournament.core.port.output.repository.BoardEntryRepository;
import thor.bridge_tournament.core.port.output.repository.TournamentRepository;

import java.util.UUID;
import java.util.List;
import java.util.Optional;

@RequiredArgsConstructor
@Slf4j
public class BoardEntryConfirmationServiceImpl implements BoardEntryConfirmationService {
    private final BoardEntryRepository entries;
    private final TournamentRepository tournaments;
    private final TransactionalManager transactions;
    private final BoardEntryWorkflow workflow;
    private final TournamentScoring scoring;

    @Override
    public BoardEntryConfirmationOutcome confirm(UUID userId, UUID entryId, int revision) {
        return respond(userId, entryId, revision, true);
    }

    @Override
    public BoardEntryConfirmationOutcome reject(UUID userId, UUID entryId, int revision) {
        return respond(userId, entryId, revision, false);
    }

    private BoardEntryConfirmationOutcome respond(UUID userId, UUID entryId, int revision, boolean approve) {
        return transactions.executeTransactional(() -> {
            // Every writer takes the tournament lock before the entry lock as well.
            Tournament tournament = entries.findTournamentId(entryId)
                    .map(tournaments::getByIdForUpdate).map(TournamentMapper::fromDto).orElse(null);
            Optional<BoardEntryDto> saved = entries.findByIdForUpdate(entryId);
            if (saved.isEmpty()) {
                return BoardEntryConfirmationOutcome.ALREADY_PROCESSED;
            }
            BoardEntryDto entry = saved.get();
            if (!workflow.isOpponent(entry, userId)) {
                throw new TournamentAccessException(tournament == null ? null : tournament.getUuid(), TournamentAccessException.Reason.OPPONENT_REQUIRED_FOR_CONFIRMATION);
            }
            if (revision != entry.revision()) {
                throw new BoardEntryStateException(BoardEntryStateException.Reason.CONFIRMATION_STALE);
            }
            if (entry.status() == BoardEntryStatus.APPROVED) {
                return BoardEntryConfirmationOutcome.ALREADY_PROCESSED;
            }
            if (tournament == null) {
                throw new ResourceNotFoundException("Турнир для подтверждения результата не найден.");
            }
            tournament.checkEntryAllowed();
            if (!approve) {
                entries.softDelete(entryId);
                workflow.afterRejected(BoardEntryMapper.toDto(BoardEntryMapper.fromDto(entry)));
                logDecision(tournament, entry, userId, BoardEntryConfirmationOutcome.REJECTED);
                return BoardEntryConfirmationOutcome.REJECTED;
            }
            BoardEntry approved = BoardEntryMapper.fromDto(entry);
            approved.approve();
            BoardEntryDto dto = BoardEntryMapper.toDto(approved);
            entries.save(dto);
            List<BoardEntryDto> protocol = entries.findByTournamentId(tournament.getUuid()).stream()
                    .filter(row -> row.board().id().equals(dto.board().id())).toList();
            PairBoardResult result = BoardEntryResults.calculate(dto, protocol, scoring.createCalculator(tournament),
                    tournament.getCountType().getFormatStandardName());
            workflow.afterSaved(result, TournamentMapper.toDto(tournament));
            logDecision(tournament, dto, userId, BoardEntryConfirmationOutcome.APPROVED);
            return BoardEntryConfirmationOutcome.APPROVED;
        });
    }

    private void logDecision(Tournament tournament, BoardEntryDto entry, UUID actor, BoardEntryConfirmationOutcome outcome) {
        transactions.afterCommit(() -> log.info(
                "tournament_result_decided tournament_id={} actor_id={} writer_id={} entry_id={} board_number={} revision={} outcome={}",
                tournament.getUuid(), actor, entry.writer().id(), entry.id(), entry.board().number(), entry.revision(), outcome));
    }
}
