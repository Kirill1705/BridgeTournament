package thor.bridge_tournament.core.port.dto.board;

public record BoardEntryEditDto(BoardEntryDto entry, String countType, boolean tournamentEntry, boolean directorEntry) {}
