package thor.bridge_tournament.core.port.dto.board;

public record BoardDto(
        Integer id,
        int number,
        String dealer,
        String vulnerable,
        DealDto deal,
        DoubleDummyDto doubleDummy
) {
    public BoardDto(Integer id, int number, String dealer, String vulnerable, DealDto deal) {
        this(id, number, dealer, vulnerable, deal, null);
    }

    public BoardDto(Integer id, int number, String dealer, String vulnerable) {
        this(id, number, dealer, vulnerable, null);
    }
}
