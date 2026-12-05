package thor.bridge_tournament.core.service;

import lombok.RequiredArgsConstructor;
import thor.bridge_tournament.core.domain.BoardEntryManager;
import thor.bridge_tournament.core.domain.tournament.CountType;
import thor.bridge_tournament.core.domain.tournament.Tournament;
import thor.bridge_tournament.core.domain.CurrentTournamentManager;
import thor.bridge_tournament.core.domain.tournament.BoardCalculator;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.exception.DomainConflictException;
import thor.bridge_tournament.core.exception.ResourceNotFoundException;
import thor.bridge_tournament.core.mapping.TournamentMapper;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.board.BoardEntryEditDto;
import thor.bridge_tournament.core.port.dto.board.LastBoardEntryDto;
import thor.bridge_tournament.core.port.dto.board.PairBoardResult;
import thor.bridge_tournament.core.port.dto.board.RawBoardEntry;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.input.BoardEntryEditService;
import thor.bridge_tournament.core.port.output.TransactionalManager;

import java.util.UUID;

@RequiredArgsConstructor
public class BoardEntryEditServiceImpl implements BoardEntryEditService {
    private final BoardEntryManager manager;
    private final TransactionalManager transactions;

    @Override
    public BoardEntryEditDto getLastEntry(UUID userId) {
        return transactions.executeTransactional(() -> {
            LastBoardEntryDto last = lastSubmission(userId);
            Tournament tournament = lockTournament(last.entryId());
            BoardEntryDto entry = loadEntry(userId, last, tournament);
            return new BoardEntryEditDto(entry, last.countType(), tournament != null, last.directorEntry());
        });
    }

    @Override
    public PairBoardResult updateLastEntry(UUID userId, UUID entryId, int revision, RawBoardEntry raw) {
        return transactions.executeTransactional(() -> {
            LastBoardEntryDto last = lastSubmission(userId);
            if (!last.entryId().equals(entryId) || last.revision() != revision) {
                throw changed();
            }
            Tournament tournament = lockTournament(entryId);
            if (tournament == null) {
                Integer boardId = manager.getBoardEntryRepository().findBoardId(entryId)
                        .orElseThrow(() -> new DomainValidationException("Последний результат удалён или отклонён. Введите его заново."));
                // Same order as ordinary standalone input: advisory lock, then entry lock.
                manager.getBoardEntryRepository().lockStandalone(userId, boardId);
            }
            BoardEntryDto previous = loadEntry(userId, last, tournament);
            // A newer submission during the dialog must never be replaced by this old dialog.
            if (!last.equals(lastSubmission(userId))) {
                throw changed();
            }
            CountType type = tournament == null ? CountType.fromStandardName(last.countType()) : tournament.getCountType();
            BoardCalculator calculator = tournament == null ? type.createCalculator(last.impTrimFraction())
                    : manager.getTournamentScoring().createCalculator(tournament);
            PairBoardResult result = manager.saveBoardEntry(userId, previous.board().id(), previous.id(), raw, calculator,
                    previous.ns(), previous.ew(), type.getFormatStandardName(), !last.directorEntry());
            if (tournament != null) {
                return manager.finishTournamentEntry(tournament, result, calculator);
            }
            manager.getWorkflow().afterSaved(result);
            return result;
        });
    }

    private LastBoardEntryDto lastSubmission(UUID userId) {
        return manager.getBoardEntryRepository().findLastSubmission(userId)
                .orElseThrow(() -> new ResourceNotFoundException("Нет последнего ввода для исправления. Сохраните результат сдачи после обновления бота."));
    }

    private Tournament lockTournament(UUID entryId) {
        CurrentTournamentManager current = manager.getCurrentTournamentManager();
        return manager.getBoardEntryRepository().findTournamentId(entryId)
                .map(current.getTournamentRepository()::getByIdForUpdate).map(TournamentMapper::fromDto).orElse(null);
    }

    private BoardEntryDto loadEntry(UUID userId, LastBoardEntryDto last, Tournament tournament) {
        BoardEntryDto entry = manager.getBoardEntryRepository().findByIdForUpdate(last.entryId())
                .orElseThrow(() -> new DomainValidationException("Последний результат удалён или отклонён. Введите его заново."));
        if (!entry.writer().id().equals(userId) || entry.revision() != last.revision()) {
            throw changed();
        }
        if (tournament != null) {
            tournament.checkEntryAllowed();
            if (last.directorEntry()) {
                tournament.checkDirector(userId);
            } else {
                PairDto pair = java.util.stream.Stream.of(entry.ns(), entry.ew()).filter(candidate ->
                        candidate.firstPlayer().id().equals(userId) || candidate.secondPlayer().id().equals(userId))
                        .findFirst().orElseThrow(() -> new DomainValidationException("Вы больше не участвуете в этой встрече"));
                if (!manager.getCurrentTournamentManager().getTournamentRepository().getAllPairs(tournament.getUuid()).contains(pair.id())) {
                    throw new DomainValidationException("Ваша пара больше не участвует в этом турнире");
                }
            }
        }
        return entry;
    }

    private DomainConflictException changed() {
        return new DomainConflictException("Последний результат уже изменён. Вызовите /fix заново.");
    }
}
