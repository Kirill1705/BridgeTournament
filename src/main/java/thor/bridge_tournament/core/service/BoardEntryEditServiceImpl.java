package thor.bridge_tournament.core.service;

import lombok.RequiredArgsConstructor;
import thor.bridge_tournament.core.domain.BoardEntryManager;
import thor.bridge_tournament.core.domain.tournament.CountType;
import thor.bridge_tournament.core.domain.tournament.ImpTranslationScale;
import thor.bridge_tournament.core.domain.tournament.MedianImpsCalculator;
import thor.bridge_tournament.core.domain.tournament.Tournament;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.mapping.TournamentMapper;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.board.BoardEntryEditDto;
import thor.bridge_tournament.core.port.dto.board.LastBoardEntryDto;
import thor.bridge_tournament.core.port.dto.board.PairBoardResult;
import thor.bridge_tournament.core.port.dto.board.RawBoardEntry;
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
            var last = lastSubmission(userId);
            var tournament = lockTournament(last.entryId());
            var entry = loadEntry(userId, last, tournament);
            return new BoardEntryEditDto(entry, last.countType(), tournament != null, last.directorEntry());
        });
    }

    @Override
    public PairBoardResult updateLastEntry(UUID userId, UUID entryId, int revision, RawBoardEntry raw) {
        return transactions.executeTransactional(() -> {
            var last = lastSubmission(userId);
            if (!last.entryId().equals(entryId) || last.revision() != revision) {
                throw changed();
            }
            var tournament = lockTournament(entryId);
            if (tournament == null) {
                var boardId = manager.getBoardEntryRepository().findBoardId(entryId)
                        .orElseThrow(() -> new DomainValidationException("Последний результат удалён или отклонён. Введите его заново."));
                // Same order as ordinary standalone input: advisory lock, then entry lock.
                manager.getBoardEntryRepository().lockStandalone(userId, boardId);
            }
            var previous = loadEntry(userId, last, tournament);
            // A newer submission during the dialog must never be replaced by this old dialog.
            if (!last.equals(lastSubmission(userId))) {
                throw changed();
            }
            var type = CountType.fromStandardName(last.countType());
            var calculator = type == CountType.MEDIAN_IMPS
                    ? new MedianImpsCalculator(last.impTrimFraction(), ImpTranslationScale.createDefault()) : type.createCalculator();
            var result = manager.saveBoardEntry(userId, previous.board().id(), previous.id(), raw, calculator,
                    previous.ns(), previous.ew(), last.countType(), !last.directorEntry());
            if (tournament != null) {
                return manager.finishTournamentEntry(tournament, result);
            }
            manager.getWorkflow().afterSaved(result);
            return result;
        });
    }

    private LastBoardEntryDto lastSubmission(UUID userId) {
        return manager.getBoardEntryRepository().findLastSubmission(userId)
                .orElseThrow(() -> new DomainValidationException("Нет последнего ввода для исправления. Сохраните результат сдачи после обновления бота."));
    }

    private Tournament lockTournament(UUID entryId) {
        var current = manager.getCurrentTournamentManager();
        return manager.getBoardEntryRepository().findTournamentId(entryId)
                .map(current.getTournamentRepository()::getByIdForUpdate).map(TournamentMapper::fromDto).orElse(null);
    }

    private BoardEntryDto loadEntry(UUID userId, LastBoardEntryDto last, Tournament tournament) {
        var entry = manager.getBoardEntryRepository().findByIdForUpdate(last.entryId())
                .orElseThrow(() -> new DomainValidationException("Последний результат удалён или отклонён. Введите его заново."));
        if (!entry.writer().id().equals(userId) || entry.revision() != last.revision()) {
            throw changed();
        }
        if (tournament != null) {
            tournament.checkEntryAllowed();
            if (last.directorEntry()) {
                tournament.checkDirector(userId);
            } else {
                var pair = java.util.stream.Stream.of(entry.ns(), entry.ew()).filter(candidate ->
                        candidate.firstPlayer().id().equals(userId) || candidate.secondPlayer().id().equals(userId))
                        .findFirst().orElseThrow(() -> new DomainValidationException("Вы больше не участвуете в этой встрече"));
                if (!manager.getCurrentTournamentManager().getTournamentRepository().getAllPairs(tournament.getUuid()).contains(pair.id())) {
                    throw new DomainValidationException("Ваша пара больше не участвует в этом турнире");
                }
            }
        }
        return entry;
    }

    private DomainValidationException changed() {
        return new DomainValidationException("Последний результат уже изменён. Вызовите /fix заново.");
    }
}
