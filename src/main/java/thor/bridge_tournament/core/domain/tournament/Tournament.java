package thor.bridge_tournament.core.domain.tournament;

import lombok.AllArgsConstructor;
import lombok.Getter;
import thor.bridge_tournament.core.domain.board.Board;
import thor.bridge_tournament.core.exception.DomainAccessDeniedException;
import thor.bridge_tournament.core.exception.DomainValidationException;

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

    private final boolean withMovement;

    public Tournament(UUID ownerId, Integer boards, Integer rounds, CountType countType, String name) {
        this(ownerId, boards, rounds, countType, name, false);
    }

    public Tournament(UUID ownerId, Integer boards, Integer rounds, CountType countType, String name, boolean withMovement) {
        this.rounds = rounds;
        if (withMovement && boards == null)
            throw new DomainValidationException("Для турнира с движением необходимо количество сдач");
        if (boards != null && boards <= 0)
            throw new DomainValidationException("boards quantity must be greater then zero");
        if (rounds != null && rounds <= 0)
            throw new DomainValidationException("Количество туров должно быть положительным");
        this.ownerId = ownerId;
        this.boards = boards;
        this.countType = countType;
        this.name = name;
        this.withMovement = withMovement;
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
        checkParticipantsCanBeChanged();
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

    public void checkPlayersCanBeAdded() {
        if (status != TournamentStatus.CREATED && !(status == TournamentStatus.STARTED && !withMovement)) {
            throw new DomainValidationException("Записаться в турнир можно в CREATED, а без движения — также в STARTED. Сейчас: " + status);
        }
    }

    public void checkPlayerCanLeave() {
        if (status != TournamentStatus.CREATED && !(!withMovement
                && (status == TournamentStatus.STARTED || status == TournamentStatus.PRELIMINARY_RESULTS))) {
            throw new DomainValidationException("Покинуть турнир можно в CREATED, а турнир без движения — также в STARTED и PRELIMINARY_RESULTS. Сейчас: " + status);
        }
    }

    public void checkParticipantsCanBeChanged() {
        if (status == TournamentStatus.FINISHED) {
            throw new DomainValidationException("Турнир завершён. Менять состав участников и судей больше нельзя.");
        }
    }

    public void checkPersonalResultsAvailable() {
        if (status != TournamentStatus.PRELIMINARY_RESULTS && status != TournamentStatus.FINISHED) {
            throw new DomainAccessDeniedException("Персональные результаты игроку доступны после публикации предварительных результатов: PRELIMINARY_RESULTS или FINISHED. Сейчас: " + status);
        }
    }

    public void checkWithMovement() {
        if (!withMovement) {
            throw new DomainValidationException("Этот турнир проводится без движения. Расписание, карточка движения и следующий тур недоступны.");
        }
    }

    public boolean canSetDeal(boolean hasDeal) {
        return status != TournamentStatus.FINISHED || !hasDeal;
    }

    public void checkHandCanBeEntered(UUID userId) {
        if (status == TournamentStatus.FINISHED && !tds.contains(userId)) {
            throw new DomainValidationException("Турнир завершён. Заполнять отсутствующие руки может только судья.");
        }
    }

    public void checkPlayerCanBeReplaced() {
        if (status == TournamentStatus.FINISHED) {
            throw new DomainValidationException("Турнир завершён. Заменять игроков больше нельзя.");
        }
    }

    public void checkEntryAllowed() {
        checkHasStarted();
        if (status == TournamentStatus.FINISHED) {
            throw new DomainValidationException("Турнир завершён. Вводить или изменять результаты больше нельзя, в том числе судье.");
        }
    }

    public void checkBoardCanBeWithdrawn() {
        checkWithMovement();
        if (status != TournamentStatus.STARTED && status != TournamentStatus.PRELIMINARY_RESULTS) {
            throw new DomainValidationException("Снимать сдачи можно только в турнире с движением в STARTED или PRELIMINARY_RESULTS. Сейчас: " + status);
        }
    }

    public void checkResultsAvailable(UUID userId) {
        if (!resultsAvailable(userId)) {
            throw new DomainAccessDeniedException("Результаты и протоколы будут доступны игрокам после публикации предварительных результатов.");
        }
    }

    public boolean resultsAvailable(UUID userId) {
        return tds.contains(userId) || status == TournamentStatus.PRELIMINARY_RESULTS || status == TournamentStatus.FINISHED;
    }

    public void checkDirector(UUID userId) {
        if (!tds.contains(userId)) {
            throw new DomainAccessDeniedException("Изменять состояние турнира может только его создатель или судья.");
        }
    }

    public List<Integer> getPossibleRoundsQuantity() {
        checkWithMovement();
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
        checkWithMovement();
        List<Board> boardList = new ArrayList<>();
        for (int i = 1; i <= boards; i++) {
            if (!usedBoardNumbers.contains(i)) {
                boardList.add(new Board(i));
            }
        }
        return boardList;
    }
}
