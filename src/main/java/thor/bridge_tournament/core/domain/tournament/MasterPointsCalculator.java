package thor.bridge_tournament.core.domain.tournament;

import thor.bridge_tournament.core.domain.player.SportCategory;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class MasterPointsCalculator {
    /** Awards whole master points, averaging the occupied places before rounding when scores are tied. */
    public Map<UUID, Integer> calculate(List<PairWithResult> results, List<PairDto> participants, int boards) {
        var awards = new HashMap<UUID, Integer>();
        results.forEach(result -> awards.put(result.pair().id(), 0));
        if (results.isEmpty() || participants.size() < 2 || boards < 9) {
            return awards;
        }
        double[] categories = participants.stream().mapToDouble(pair ->
                (new SportCategory(pair.firstPlayer().sportCategory()).value()
                        + new SportCategory(pair.secondPlayer().sportCategory()).value()) / 2).sorted().toArray();
        double quality = 0;
        for (int index = 0; index < categories.length; index++) {
            double category = categories[index];
            double contribution = category < 0 ? 0.2 - 0.12 * category : 0.2 / Math.pow(1.6, category);
            quality += contribution * Math.pow(0.95, index) / 2;
        }
        double qualityCorrection = quality >= 1 ? 1 : 1 - 0.7 * Math.log10(quality);
        double boardFactor = 2.2 * Math.log10(boards) - 2;
        int pairs = participants.size();
        double sizeFactor = pairs >= 32
                ? 0.6 * (quality + Math.log10(pairs) - 1.5) * qualityCorrection
                : 0.4 * quality * Math.log10(pairs) * qualityCorrection;
        double exponent = pairs / 8.0 * Math.max(0.5, 3 + quality - 0.5 * Math.log10(pairs));
        double regression = 1.1 * Math.pow(100 * boardFactor * sizeFactor, 1 / exponent);
        List<PairWithResult> ordered = results.stream().sorted(Comparator.comparingDouble(PairWithResult::result).reversed()).toList();
        int first = 0;
        while (first < ordered.size()) {
            int end = first + 1;
            while (end < ordered.size() && Double.compare(ordered.get(end).result(), ordered.get(first).result()) == 0) {
                end++;
            }
            double total = 0;
            for (int place = first; place < end; place++) {
                double raw = 50 * sizeFactor * boardFactor / Math.pow(regression, place);
                // The workbook replaces a first-place value of 0.5 or less with 1 before averaging ties.
                total += place == 0 && raw <= 0.5 ? 1 : raw;
            }
            double average = total / (end - first);
            int points = average > 0.5 ? (int) Math.round(average) : 0;
            for (int index = first; index < end; index++) {
                awards.put(ordered.get(index).pair().id(), points);
            }
            first = end;
        }
        return awards;
    }
}
