package thor.bridge_tournament.core.exception;

import lombok.Getter;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentEntryConflictDto;

import java.util.List;
import java.util.stream.Collectors;

@Getter
public class TournamentEntryConflictException extends DomainValidationException {
    private final List<TournamentEntryConflictDto> conflicts;

    public TournamentEntryConflictException(int boardNumber, List<TournamentEntryConflictDto> conflicts) {
        super("На сдаче " + boardNumber + " выбранные пары уже участвуют в других встречах:\n\n"
                + conflicts.stream().map(conflict -> "NS: " + pair(conflict.ns()) + "\nEW: " + pair(conflict.ew())
                        + "\nАвтор: " + (conflict.entry() == null ? "результат отсутствует" : user(conflict.entry().writer())))
                .collect(Collectors.joining("\n\n")));
        this.conflicts = List.copyOf(conflicts);
    }

    private static String pair(PairDto pair) {
        return user(pair.firstPlayer()) + " — " + user(pair.secondPlayer());
    }

    private static String user(UserDto user) {
        return user.surname() + " " + user.name();
    }
}
