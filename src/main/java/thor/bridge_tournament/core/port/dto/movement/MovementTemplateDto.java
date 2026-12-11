package thor.bridge_tournament.core.port.dto.movement;

import java.util.UUID;

public record MovementTemplateDto(UUID id, UUID authorId, String authorLabel, String description, MovementDto movement) {
}
