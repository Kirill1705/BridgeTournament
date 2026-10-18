package thor.bridge_tournament.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import thor.bridge_tournament.core.domain.player.SportCategory;
import thor.bridge_tournament.core.domain.tournament.MasterPointsCalculator;
import thor.bridge_tournament.core.domain.tournament.PairWithResult;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class MasterPointsCalculatorTests {
    private final MasterPointsCalculator calculator = new MasterPointsCalculator();

    @Test
    void reproducesWorkbookWithTwelvePairsAndEighteenBoards() {
        var participants = workbookPairs();
        var results = ranks(participants);
        var awards = calculator.calculate(results, participants, 18);
        assertEquals(List.of(4, 2, 1, 1, 0, 0, 0, 0, 0, 0, 0, 0),
                results.stream().map(result -> awards.get(result.pair().id())).toList());
        var shuffled = new ArrayList<>(participants);
        Collections.reverse(shuffled);
        assertEquals(awards, calculator.calculate(results.reversed(), shuffled, 18));
    }

    @ParameterizedTest
    @CsvSource({"2,3", "3,2", "4,2", "5,2"})
    void averagesEveryOccupiedPlaceBeforeRoundingForTiesOfAnySize(int tied, int expected) {
        var participants = workbookPairs();
        var results = new ArrayList<>(ranks(participants));
        for (int index = 0; index < tied; index++) {
            results.set(index, new PairWithResult(participants.get(index), 100));
        }
        var awards = calculator.calculate(results, participants, 18);
        assertTrue(results.subList(0, tied).stream().allMatch(result -> awards.get(result.pair().id()) == expected));
    }

    @Test
    void tieBelowHalfPointThresholdAwardsNothingEvenWhenOnePlaceAloneWouldReceiveOne() {
        var participants = workbookPairs();
        var results = new ArrayList<>(ranks(participants));
        results.set(4, new PairWithResult(participants.get(4), results.get(3).result()));
        var awards = calculator.calculate(results, participants, 18);
        assertEquals(0, awards.get(participants.get(3).id()));
        assertEquals(0, awards.get(participants.get(4).id()));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 8})
    void insufficientBoardsGiveZeroInsteadOfUndefinedNumbers(int boards) {
        var participants = workbookPairs();
        assertTrue(calculator.calculate(ranks(participants), participants, boards).values().stream().allMatch(value -> value == 0));
    }

    @Test
    void emptyTournamentAndSinglePairHaveNoAwards() {
        var participants = List.of(pair(2d, 2d));
        assertTrue(calculator.calculate(List.of(), participants, 18).isEmpty());
        assertEquals(0, calculator.calculate(ranks(participants), participants, 18).get(participants.getFirst().id()));
    }

    @Test
    void usesAveragePairCategoryAndDefaultsOnlyMissingCategories() {
        var participants = workbookPairs();
        var differentCategories = new ArrayList<>(participants);
        var original = participants.get(4);
        differentCategories.set(4, new PairDto(original.id(), profile(1d), profile(3d)));
        assertEquals(calculator.calculate(ranks(participants), participants, 18),
                calculator.calculate(ranks(participants), differentCategories, 18));
        var defaultCategories = IntStream.range(0, 12).mapToObj(index -> pair(5d, 5d)).toList();
        var absentCategories = defaultCategories.stream()
                .map(pair -> new PairDto(pair.id(), profile(null), profile(null))).toList();
        assertEquals(calculator.calculate(ranks(defaultCategories), defaultCategories, 18),
                calculator.calculate(ranks(defaultCategories), absentCategories, 18));
    }

    @ParameterizedTest
    @ValueSource(doubles = {Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY})
    void nonFiniteCategoriesCannotPoisonMasterPoints(double value) {
        assertThrows(DomainValidationException.class, () -> new SportCategory(value));
    }

    @Test
    void preservesWorkbooksFirstPlaceMinimum() {
        var participants = IntStream.range(0, 12).mapToObj(index -> pair(5d, 5d)).toList();
        var awards = calculator.calculate(ranks(participants), participants, 9);
        assertEquals(1, awards.get(participants.getFirst().id()));
        assertTrue(participants.subList(1, participants.size()).stream().allMatch(pair -> awards.get(pair.id()) == 0));
    }

    @ParameterizedTest
    @CsvSource({"32,18,5,6,4,3,2", "40,24,-2,122,93,70,53"})
    void largeFieldsUseNumberOfPairsAndSupportStrongNegativeCategories(int pairs, int boards, double category,
                                                                    int first, int second, int third, int fourth) {
        var participants = IntStream.range(0, pairs).mapToObj(index -> pair(category, category)).toList();
        var awards = calculator.calculate(ranks(participants), participants, boards);
        assertEquals(List.of(first, second, third, fourth), participants.subList(0, 4).stream()
                .map(pair -> awards.get(pair.id())).toList());
    }

    private List<PairDto> workbookPairs() {
        return List.of(5d, 4d, 5d, 5d, 2d, 3d, 5d, 5d, 5d, 5d, 5d, 2.5)
                .stream().map(category -> pair(category, category)).toList();
    }

    private List<PairWithResult> ranks(List<PairDto> pairs) {
        return IntStream.range(0, pairs.size()).mapToObj(index -> new PairWithResult(pairs.get(index), pairs.size() - index)).toList();
    }

    private PairDto pair(Double firstCategory, Double secondCategory) {
        return new PairDto(UUID.randomUUID(), profile(firstCategory), profile(secondCategory));
    }

    private UserDto profile(Double category) {
        return new UserDto(UUID.randomUUID(), null, "Имя", "Фамилия", category);
    }
}
