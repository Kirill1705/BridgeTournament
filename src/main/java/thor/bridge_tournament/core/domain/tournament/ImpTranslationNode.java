package thor.bridge_tournament.core.domain.tournament;


public record ImpTranslationNode(int min, int max, int imps) implements Comparable<ImpTranslationNode> {
    public ImpTranslationNode {
        if (min>=max)
            throw new IllegalArgumentException("max should be greater then min");
        if (min < 0 || imps < 0)
            throw new IllegalArgumentException("imps and points should be greater then zero");
    }
    @Override
    public int compareTo(ImpTranslationNode node) {
        return Integer.compare(min, node.min);
    }
}
