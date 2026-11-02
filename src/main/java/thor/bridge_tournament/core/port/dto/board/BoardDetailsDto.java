package thor.bridge_tournament.core.port.dto.board;

/** Optional board data imported from PBN; when persisted, represents the final snapshot of both fields. */
public record BoardDetailsDto(DealDto deal, DoubleDummyDto doubleDummy) {}
