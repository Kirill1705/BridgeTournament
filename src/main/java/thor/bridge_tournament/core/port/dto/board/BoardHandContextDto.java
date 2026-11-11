package thor.bridge_tournament.core.port.dto.board;

import java.util.UUID;

public record BoardHandContextDto(UUID tournamentId, String tournamentName, boolean directorFallback) {
}
