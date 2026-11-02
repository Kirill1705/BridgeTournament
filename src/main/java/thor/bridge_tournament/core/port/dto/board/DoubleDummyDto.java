package thor.bridge_tournament.core.port.dto.board;

import java.util.Map;

public record DoubleDummyDto(Map<String, TricksDto> tricks) {
    public DoubleDummyDto {
        tricks = Map.copyOf(tricks);
    }

    public record TricksDto(int clubs, int diamonds, int hearts, int spades, int noTrump) {}
}
