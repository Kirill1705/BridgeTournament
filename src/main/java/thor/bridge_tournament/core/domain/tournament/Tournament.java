package thor.bridge_tournament.core.domain.tournament;

import lombok.AllArgsConstructor;
import lombok.Getter;
import thor.bridge_tournament.core.domain.board.Board;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.exception.TournamentAccessException;
import thor.bridge_tournament.core.exception.TournamentModeException;
import thor.bridge_tournament.core.exception.TournamentStateException.Operation;
import thor.bridge_tournament.core.exception.TournamentStateException;

import java.util.*;

@Getter
@AllArgsConstructor
public class Tournament {
    private final UUID ownerId;

    private final Integer boards;

    private final Integer rounds;

    private String name;

    private UUID uuid;

    private Set<UUID> tds = new HashSet<>();

    private CountType countType;

    private TournamentStatus status = TournamentStatus.CREATED;

    @Getter(lombok.AccessLevel.NONE)
    private final boolean hasSchedule;

    private final boolean teamMovement;

    public Tournament(UUID ownerId, Integer boards, Integer rounds, String name, UUID uuid, Set<UUID> tds,
                      CountType countType, TournamentStatus status, boolean withMovement) {
        this(ownerId, boards, rounds, name, uuid, tds, countType, status, withMovement, false);
    }

    public Tournament(UUID ownerId, Integer boards, Integer rounds, CountType countType, String name) {
        this(ownerId, boards, rounds, countType, name, false);
    }

    public Tournament(UUID ownerId, Integer boards, Integer rounds, CountType countType, String name, boolean withMovement) {
        this.rounds = rounds;
        if (withMovement && boards == null)
            throw new DomainValidationException("Для турнира с движением необходимо количество сдач");
        if (boards != null && boards <= 0)
            throw new DomainValidationException("Количество сдач должно быть положительным.");
        if (rounds != null && rounds <= 0)
            throw new DomainValidationException("Количество туров должно быть положительным");
        this.ownerId = ownerId;
        this.boards = boards;
        this.countType = countType;
        this.name = name;
        this.hasSchedule = withMovement;
        this.teamMovement = false;
        tds.add(ownerId);
    }

    public void start() {
        changeStatus(TournamentStatus.STARTED, Operation.START);
    }

    public void cancelStart() {
        checkWithMovement();
        changeStatus(TournamentStatus.CREATED, Operation.CANCEL_START);
    }

    public void setPreliminaryResultsStatus() {
        changeStatus(TournamentStatus.PRELIMINARY_RESULTS, Operation.PUBLISH_RESULTS);
    }

    public void finish() {
        changeStatus(TournamentStatus.FINISHED, Operation.FINISH);
    }

    private void changeStatus(TournamentStatus target, Operation operation) {
        boolean allowed = switch (status) {
            case CREATED -> target == TournamentStatus.STARTED;
            case STARTED -> target == TournamentStatus.PRELIMINARY_RESULTS || target == TournamentStatus.CREATED;
            case PRELIMINARY_RESULTS -> target == TournamentStatus.FINISHED;
            case FINISHED -> false;
        };
        if (!allowed) {
            throw invalidState(operation);
        }
        status = target;
    }

    public void addTd(UUID tdId) {
        checkParticipantsCanBeChanged();
        tds.add(tdId);
    }

    public void checkCreated() {
        if (status != TournamentStatus.CREATED) {
            throw invalidState(Operation.CHANGE_SETUP);
        }
    }

    public void checkHasStarted() {
        if (status == TournamentStatus.CREATED) {
            throw invalidState(Operation.REQUIRE_STARTED);
        }
    }

    public void checkPlayersCanBeAdded() {
        if (status == TournamentStatus.FINISHED) {
            throw invalidState(Operation.REGISTER);
        }
    }

    public void checkPlayerCanLeave() {
        if (status != TournamentStatus.CREATED && !(!hasSchedule
                && (status == TournamentStatus.STARTED || status == TournamentStatus.PRELIMINARY_RESULTS))) {
            throw invalidState(Operation.LEAVE);
        }
    }

    public void checkParticipantsCanBeChanged() {
        if (status == TournamentStatus.FINISHED) {
            throw invalidState(Operation.CHANGE_PARTICIPANTS);
        }
    }

    public void checkPersonalResultsAvailable() {
        if (status != TournamentStatus.PRELIMINARY_RESULTS && status != TournamentStatus.FINISHED) {
            throw new TournamentAccessException(uuid, TournamentAccessException.Reason.PERSONAL_RESULTS_NOT_PUBLISHED);
        }
    }

    public boolean hasSchedule() {
        return hasSchedule;
    }

    public void checkWithMovement() {
        if (!hasSchedule) {
            throw new TournamentModeException(uuid, TournamentModeException.Requirement.MOVEMENT);
        }
    }

    public boolean canSetDeal(boolean hasDeal) {
        return status != TournamentStatus.FINISHED || !hasDeal;
    }

    public void checkHandCanBeEntered(UUID userId) {
        if (status == TournamentStatus.FINISHED && !tds.contains(userId)) {
            throw new TournamentAccessException(uuid, TournamentAccessException.Reason.FINISHED_HANDS_DIRECTOR_ONLY);
        }
    }

    public void checkPlayerCanBeReplaced() {
        if (status == TournamentStatus.FINISHED) {
            throw invalidState(Operation.REPLACE_PLAYER);
        }
    }

    public void checkEntryAllowed() {
        checkHasStarted();
        if (status == TournamentStatus.FINISHED) {
            throw invalidState(Operation.ENTER_RESULT);
        }
    }

    public void checkBoardCanBeWithdrawn() {
        if (status != TournamentStatus.STARTED && status != TournamentStatus.PRELIMINARY_RESULTS) {
            throw invalidState(Operation.WITHDRAW_BOARD);
        }
    }

    public void checkResultsAvailable(UUID userId) {
        if (!resultsAvailable(userId)) {
            throw new TournamentAccessException(uuid, TournamentAccessException.Reason.RESULTS_NOT_PUBLISHED);
        }
    }

    public boolean resultsAvailable(UUID userId) {
        return tds.contains(userId) || status == TournamentStatus.PRELIMINARY_RESULTS || status == TournamentStatus.FINISHED;
    }

    public void checkDirector(UUID userId) {
        if (!tds.contains(userId)) {
            throw new TournamentAccessException(uuid, TournamentAccessException.Reason.DIRECTOR_REQUIRED);
        }
    }

    private TournamentStateException invalidState(Operation operation) {
        return new TournamentStateException(uuid, status, operation);
    }

    public List<Integer> getPossibleRoundsQuantity() {
        if (boards == null) throw new TournamentModeException(uuid, TournamentModeException.Requirement.MOVEMENT);
        List<Integer> result = new ArrayList<>();
        if (rounds != null) {
            result.add(rounds);
        }
        for (int boardSetSize = 2; boardSetSize <= boards/2; boardSetSize++) {
            if (boards % boardSetSize == 0) {
                result.add(boards / boardSetSize);
            }
        }
        result.add(boards);
        Set<Integer> used = new HashSet<>(result);
        for (int rounds = boards; rounds > 0; rounds --) {
            if (!used.contains(rounds)) {
                result.add(rounds);
            }
        }
        return result;
    }

    public List<Board> generateBoards(Set<Integer> usedBoardNumbers) {
        if (boards == null) throw new TournamentModeException(uuid, TournamentModeException.Requirement.MOVEMENT);
        List<Board> boardList = new ArrayList<>();
        for (int i = 1; i <= boards; i++) {
            if (!usedBoardNumbers.contains(i)) {
                boardList.add(new Board(i));
            }
        }
        return boardList;
    }
}
