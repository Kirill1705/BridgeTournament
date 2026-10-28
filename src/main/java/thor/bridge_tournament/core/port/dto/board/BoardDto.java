package thor.bridge_tournament.core.port.dto.board;

public record BoardDto(
        Integer id,
        int number,
        String dealer,
        String vulnerable,
        DealDto deal
) {
    public BoardDto(Integer id, int number, String dealer, String vulnerable) {
        this(id, number, dealer, vulnerable, null);
    }
}
