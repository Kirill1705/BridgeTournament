package thor.bridge_tournament.core.domain.board;

public enum Direction {
    N,
    E,
    S,
    W;
    public Direction next() {
        return values()[(ordinal() + 1) % 4];
    }

    public boolean isNS() {
        return this == N || this == S;
    }
    public boolean isEW() {
        return !isNS();
    }
}
