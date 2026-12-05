package thor.bridge_tournament.localapi;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import thor.bridge_tournament.core.exception.BoardAnalysisException;
import thor.bridge_tournament.core.exception.BoardNotFoundException;
import thor.bridge_tournament.core.exception.BoardWithdrawalConfirmationRequiredException;
import thor.bridge_tournament.core.exception.DealsUniqueMovementException;
import thor.bridge_tournament.core.exception.DomainAccessDeniedException;
import thor.bridge_tournament.core.exception.DomainConflictException;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.exception.HandConflictConfirmationRequiredException;
import thor.bridge_tournament.core.exception.HandOverwriteConfirmationRequiredException;
import thor.bridge_tournament.core.exception.MovementNotFoundException;
import thor.bridge_tournament.core.exception.PairTableUniqueException;
import thor.bridge_tournament.core.exception.PairUniqueMovementException;
import thor.bridge_tournament.core.exception.ResourceNotFoundException;
import thor.bridge_tournament.core.exception.TheSameBoardInRoundException;
import thor.bridge_tournament.core.exception.TheSameTableInRoundException;
import thor.bridge_tournament.core.exception.TournamentEntryConflictException;
import thor.bridge_tournament.core.exception.TournamentNotFoundException;

@RestControllerAdvice
public class ApiErrors extends ResponseEntityExceptionHandler {
    private static final Logger LOG = LoggerFactory.getLogger(ApiErrors.class);

    @ExceptionHandler(DomainValidationException.class)
    public ProblemDetail validation(DomainValidationException error) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.valueOf(422), error.getMessage());
    }

    @ExceptionHandler(DomainAccessDeniedException.class)
    public ProblemDetail accessDenied(DomainAccessDeniedException error) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, error.getMessage());
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ProblemDetail resourceNotFound(ResourceNotFoundException error) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, error.getMessage());
    }

    @ExceptionHandler(DomainConflictException.class)
    public ProblemDetail stateConflict(DomainConflictException error) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, error.getMessage());
    }

    @ExceptionHandler(TournamentEntryConflictException.class)
    public ProblemDetail entryConflict(TournamentEntryConflictException error) {
        return conflict("entry-conflict", error, "conflicts", error.getConflicts());
    }

    @ExceptionHandler(BoardWithdrawalConfirmationRequiredException.class)
    public ProblemDetail withdrawalConflict(BoardWithdrawalConfirmationRequiredException error) {
        return conflict("withdrawal-confirmation-required", error, "entry", error.getEntry());
    }

    @ExceptionHandler(HandConflictConfirmationRequiredException.class)
    public ProblemDetail handConflict(HandConflictConfirmationRequiredException error) {
        return conflict("hand-conflict", error, "conflict", error.getConflict());
    }

    @ExceptionHandler(HandOverwriteConfirmationRequiredException.class)
    public ProblemDetail handOverwrite(HandOverwriteConfirmationRequiredException error) {
        return conflict("hand-overwrite-confirmation-required", error, "previousHand", error.getPreviousHand());
    }

    @ExceptionHandler(BoardNotFoundException.class)
    public ProblemDetail boardNotFound(BoardNotFoundException error) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "Сдача " + error.getBoardNumber() + " не найдена.");
    }

    @ExceptionHandler(TournamentNotFoundException.class)
    public ProblemDetail tournamentNotFound() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "Текущий турнир не найден.");
    }

    @ExceptionHandler({MovementNotFoundException.class, DealsUniqueMovementException.class, PairTableUniqueException.class,
            PairUniqueMovementException.class, TheSameBoardInRoundException.class, TheSameTableInRoundException.class})
    public ProblemDetail movementValidation(RuntimeException error) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.valueOf(422), error.getMessage());
    }

    @ExceptionHandler(BoardAnalysisException.class)
    public ProblemDetail analysisUnavailable(BoardAnalysisException error) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, error.getMessage());
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ProblemDetail integrityConflict(DataIntegrityViolationException error) {
        LOG.debug("Local API write violates a database constraint", error);
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "Операция конфликтует с сохранёнными данными.");
    }

    @ExceptionHandler(Exception.class)
    public ProblemDetail unexpected(Exception error) {
        LOG.error("Local API request failed", error);
        return ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR, "Не удалось выполнить запрос.");
    }

    public static ProblemDetail conflict(String code, Exception error, String field, Object value) {
        return conflict(code, error.getMessage(), field, value);
    }

    public static ProblemDetail conflict(String code, String message, String field, Object value) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, message);
        problem.setProperty("code", code);
        problem.setProperty(field, value);
        return problem;
    }
}
