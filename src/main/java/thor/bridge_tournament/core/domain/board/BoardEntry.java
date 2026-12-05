package thor.bridge_tournament.core.domain.board;

import lombok.Getter;
import thor.bridge_tournament.core.domain.Contract;
import thor.bridge_tournament.core.domain.card.Card;
import thor.bridge_tournament.core.domain.player.User;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.exception.InvalidTrickResultException;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;

import java.util.UUID;
import java.util.Objects;

@Getter
public class BoardEntry {
    private final UUID uuid;
    private final Board board;
    private final PairDto ns;
    private final PairDto ew;
    private final User writer;

    private Contract contract;
    private Direction declarer;
    private Card lead;
    private int result;

    private int points;
    private BoardEntryStatus status;
    private final int revision;

    public BoardEntry(UUID uuid, Board board, PairDto ns, PairDto ew, Contract contract, Direction declarer, Card lead, int result, User writer) {
        this(uuid, board, ns, ew, contract, declarer, lead, result, writer, BoardEntryStatus.APPROVED, 0);
    }

    public BoardEntry(UUID uuid, Board board, PairDto ns, PairDto ew, Contract contract, Direction declarer,
                      Card lead, int result, User writer, BoardEntryStatus status, int revision) {
        this.board = board;
        this.ns = ns;
        this.ew = ew;
        this.uuid = uuid;
        this.writer = writer;
        this.status = Objects.requireNonNull(status);
        if (revision < 0) {
            throw new DomainValidationException("Версия результата не может быть отрицательной");
        }
        this.revision = revision;
        setResult(contract, declarer, lead, result);
    }

    public void approve() {
        status = BoardEntryStatus.APPROVED;
    }

    public boolean isApproved() {
        return status == BoardEntryStatus.APPROVED;
    }

    public String leadWarning() {
        if (board.getDeal() == null || contract.denomination() == null || declarer == null || lead == null) return null;
        Direction leader = Direction.values()[(declarer.ordinal() + 1) % 4];
        if (!board.getDeal().hands().containsKey(leader)) {
            return board.getDeal().hands().entrySet().stream().filter(hand -> hand.getValue().cards().contains(lead))
                    .map(hand -> "Некорректная атака: карта " + lead.toName() + " находится в руке "
                            + hand.getKey() + ", а первый ход делает " + leader + ".")
                    .findFirst().orElse(null);
        }
        return board.getDeal().hands().get(leader).cards().contains(lead) ? null
                : "Некорректная атака: карта " + lead.toName() + " отсутствует в руке " + leader + ".";
    }

    public void validateLead() {
        String warning = leadWarning();
        if (warning != null) throw new DomainValidationException(warning);
    }

    public void setResult(Contract contract, Direction declarer, Card lead, int result) {
        if (contract == null)
            throw new NullPointerException();
        int minResult = -(contract.level() + 6);
        int maxResult = minResult + 13;
        if (result < minResult || result > maxResult)
            throw new InvalidTrickResultException(result, minResult, maxResult);
        points = BoardResultCalculator.VALUE.calculate(board, declarer, contract, result);
        this.contract = contract;
        this.declarer = declarer;
        this.lead = lead;
        this.result = result;
    }
}
