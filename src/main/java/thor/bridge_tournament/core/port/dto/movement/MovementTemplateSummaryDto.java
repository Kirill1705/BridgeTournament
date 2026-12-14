package thor.bridge_tournament.core.port.dto.movement;

import java.util.UUID;

public record MovementTemplateSummaryDto(UUID id, String type, int pairsCount, int roundsCount, String description) {
}
