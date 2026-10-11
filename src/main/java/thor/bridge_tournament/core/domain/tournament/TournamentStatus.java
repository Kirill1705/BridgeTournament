package thor.bridge_tournament.core.domain.tournament;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum TournamentStatus {
    CREATED("Создан"),
    STARTED("Идёт"),
    PRELIMINARY_RESULTS("Предварительные результаты"),
    FINISHED("Завершён");

    private final String displayName;
}
