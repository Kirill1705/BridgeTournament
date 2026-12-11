package thor.bridge_tournament.presentation.telegram;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum BoardLookupMode {
    INTERNAL_ID("id", "По внутреннему ID"),
    TOURNAMENT_NUMBER("number", "По номеру в турнире");

    private final String callback;
    private final String label;
}
