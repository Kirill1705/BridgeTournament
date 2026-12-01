package thor.bridge_tournament.core.domain;

import lombok.RequiredArgsConstructor;
import thor.bridge_tournament.core.domain.settings.TournamentSettings;
import thor.bridge_tournament.core.domain.tournament.BoardCalculator;
import thor.bridge_tournament.core.domain.tournament.CountType;
import thor.bridge_tournament.core.domain.tournament.Tournament;
import thor.bridge_tournament.core.port.output.repository.TournamentSettingsRepository;

import java.util.UUID;

@RequiredArgsConstructor
public class TournamentScoring {
    private final TournamentSettingsRepository settings;

    public BoardCalculator createCalculator(Tournament tournament) {
        return createCalculator(tournament.getUuid(), tournament.getCountType());
    }

    public BoardCalculator createCalculator(UUID tournamentId, CountType countType) {
        if (countType == CountType.MEDIAN_IMPS) {
            double trim = settings.find(tournamentId, TournamentSettings.IMP_TRIM)
                    .orElseGet(TournamentSettings.IMP_TRIM::defaultValue);
            return countType.createCalculator(trim);
        }
        return countType.createCalculator();
    }
}
