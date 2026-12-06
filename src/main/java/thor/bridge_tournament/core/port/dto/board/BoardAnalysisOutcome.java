package thor.bridge_tournament.core.port.dto.board;

import java.util.UUID;

public record BoardAnalysisOutcome(UUID jobId, DoubleDummyDto analysis, String failure) {}
