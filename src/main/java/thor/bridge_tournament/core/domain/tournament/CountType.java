package thor.bridge_tournament.core.domain.tournament;

import thor.bridge_tournament.core.domain.settings.TournamentSettings;

public enum CountType {
    MEDIAN_IMPS,
    MP;
    public BoardCalculator createCalculator() {
        return createCalculator(TournamentSettings.IMP_TRIM.defaultValue());
    }

    public BoardCalculator createCalculator(double impTrimFraction) {
        return switch (this) {
            case MEDIAN_IMPS -> new MedianImpsCalculator(impTrimFraction, ImpTranslationScale.createDefault());
            case MP -> new MpBoardCalculator();
        };
    }

    public TournamentCalculator createTournamentCalculator() {
        return switch (this) {
            case MEDIAN_IMPS -> new ImpTournamentCalculator();
            case MP -> new MpTournamentCalculator();
        };
    }

    public double opponentPoints(double points) {
        return switch (this) {
            case MEDIAN_IMPS -> -points;
            case MP -> 100d - points;
        };
    }

    public String getFormatStandardName() {
        return switch (this) {
            case MEDIAN_IMPS -> "IMP";
            case MP -> "MP";
        };
    }

    public static CountType fromStandardName(String name) {
        return switch (name) {
            case "IMP" -> CountType.MEDIAN_IMPS;
            case "MP" -> CountType.MP;
            default -> throw new IllegalStateException(name);
        };
    }
}
