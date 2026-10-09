package thor.bridge_tournament.core.domain.tournament;

import lombok.AllArgsConstructor;
import lombok.Getter;
import thor.bridge_tournament.core.domain.board.Board;
import thor.bridge_tournament.core.exception.DomainValidationException;

import java.util.*;

@Getter
@AllArgsConstructor
public class Tournament {
    private final UUID ownerId;

    private final int boards;

    private final Integer rounds;

    private String name;

    private UUID uuid;

    private Set<UUID> tds = new HashSet<>();

    private CountType countType;

    private TournamentStatus status = TournamentStatus.CREATED;

    public Tournament(UUID ownerId, int boards, Integer rounds, CountType countType, String name) {
        this.rounds = rounds;
        if (boards <= 0)
            throw new DomainValidationException("boards quantity must be greater then zero");
        this.ownerId = ownerId;
        this.boards = boards;
        this.countType = countType;
        this.name = name;
        tds.add(ownerId);
    }

    public void start() {
        changeStatus(TournamentStatus.STARTED);
    }

    public void setPreliminaryResultsStatus() {
        changeStatus(TournamentStatus.PRELIMINARY_RESULTS);
    }

    public void finish() {
        changeStatus(TournamentStatus.FINISHED);
    }

    private void changeStatus(TournamentStatus target) {
        boolean allowed = switch (status) {
            case CREATED -> target == TournamentStatus.STARTED;
            case STARTED -> target == TournamentStatus.PRELIMINARY_RESULTS;
            case PRELIMINARY_RESULTS -> target == TournamentStatus.FINISHED;
            case FINISHED -> false;
        };
        if (!allowed) {
            throw new DomainValidationException("Нельзя изменить состояние турнира с " + status + " на " + target
                    + ". Допустим только следующий этап: CREATED → STARTED → PRELIMINARY_RESULTS → FINISHED.");
        }
        status = target;
    }

    public void addTd(UUID tdId) {
        checkCreated();
        tds.add(tdId);
    }

    public void checkCreated() {
        if (status != TournamentStatus.CREATED) {
            throw new DomainValidationException("Изменять участников и параметры турнира можно только в состоянии CREATED. Сейчас: " + status);
        }
    }

    public void checkHasStarted() {
        if (status == TournamentStatus.CREATED) {
            throw new DomainValidationException("Турнир ещё не начался");
        }
    }

    public void checkEntryAllowed() {
        checkHasStarted();
        if (status == TournamentStatus.FINISHED) {
            throw new DomainValidationException("Турнир завершён. Вводить или изменять результаты больше нельзя, в том числе судье.");
        }
    }

    public void checkResultsAvailable(UUID userId) {
        if (!tds.contains(userId) && (status == TournamentStatus.CREATED || status == TournamentStatus.STARTED)) {
            throw new DomainValidationException("Результаты и протоколы будут доступны игрокам после публикации предварительных результатов.");
        }
    }

    public void checkDirector(UUID userId) {
        if (!tds.contains(userId)) {
            throw new DomainValidationException("Изменять состояние турнира может только его создатель или судья.");
        }
    }

    public List<Integer> getPossibleRoundsQuantity() {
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
        List<Board> boardList = new ArrayList<>();
        for (int i = 1; i <= boards; i++) {
            if (!usedBoardNumbers.contains(i)) {
                boardList.add(new Board(i));
            }
        }
        return boardList;
    }
}
