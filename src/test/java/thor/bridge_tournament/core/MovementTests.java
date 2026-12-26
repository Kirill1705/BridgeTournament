package thor.bridge_tournament.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.MethodSource;
import thor.bridge_tournament.core.domain.movement.*;
import thor.bridge_tournament.core.domain.movement.Movement;
import thor.bridge_tournament.core.domain.movement.MovementBodyNode;
import thor.bridge_tournament.core.domain.tournament.*;
import thor.bridge_tournament.core.domain.tournament.TournamentNode;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.exception.TournamentParticipationException;
import thor.bridge_tournament.core.port.dto.movement.MovementDto;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.infrastructure.mapping.MovementMapper;

import java.nio.file.Path;
import java.nio.file.Files;
import java.util.*;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public class MovementTests {
    @ParameterizedTest
    @MethodSource("catalog")
    public void generatedCatalogIsValidAndOddSchedulesContainOnlyRealPairs(Path path) throws Exception {
        MovementDto dto = readMovement(path);
        MovementDto restored = MovementMapper.toDto(MovementMapper.toEntity(dto));
        assertEquals(dto, restored);
        Movement movement = thor.bridge_tournament.core.mapping.MovementMapper.fromDto(restored);
        var selector = new AverageBoardSelector(IntStream.rangeClosed(1, dto.roundsCount() * 2).boxed().toList(), dto.roundsCount());
        List<PairDto> realPairs = pairs(dto.pairsCount() - 1);
        List<TournamentNode> nodes = movement.scheduleTournament(selector, realPairs, UUID.randomUUID());
        assertEquals(dto.roundsCount() * (dto.pairsCount() / 2 - 1), nodes.size());
        assertTrue(nodes.stream().allMatch(node -> realPairs.contains(node.ns()) && realPairs.contains(node.ew())));
        List<Integer> tables = IntStream.range(0, realPairs.size() / 2).boxed().toList();
        IntStream.rangeClosed(1, dto.roundsCount()).forEach(round ->
                assertEquals(tables, nodes.stream().filter(node -> node.round() == round)
                        .map(TournamentNode::table).sorted().toList(), path + ", round " + round));
        for (PairDto pair : realPairs) {
            List<TournamentNode> games = nodes.stream().filter(node -> pair.equals(node.ns()) || pair.equals(node.ew())).toList();
            assertEquals(games.size(), games.stream().map(TournamentNode::round).distinct().count());
            List<Integer> boards = games.stream().flatMap(node -> node.boards().stream()).toList();
            assertEquals(boards.size(), new HashSet<>(boards).size());
        }
    }

    private static Stream<Path> catalog() throws Exception {
        try (Stream<Path> paths = Files.list(Path.of("movements", "howell"))) {
            List<Path> files = paths.filter(path -> path.toString().endsWith(".json")).sorted().toList();
            var expected = new HashSet<String>();
            for (int pairs = 6; pairs <= 20; pairs += 2) {
                for (int rounds = pairs / 2; rounds < pairs; rounds++) {
                    if ((pairs == 6 || pairs == 8) && rounds == 5) continue;
                    expected.add("howell-p%02d-r%02d.json".formatted(pairs, rounds));
                }
            }
            assertEquals(expected, files.stream().map(path -> path.getFileName().toString()).collect(java.util.stream.Collectors.toSet()));
            return files.stream();
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {6, 8, 10, 12, 14})
    public void storedMovementsKeepRoundsPairsAndScheduleTheSpecifiedBoards(int pairCount) throws Exception {
        MovementDto original = readMovement(pairCount);
        MovementDto restored = MovementMapper.toDto(MovementMapper.toEntity(original));
        assertEquals(original, restored);
        List<PairDto> pairs = pairs(pairCount);
        Movement movement = thor.bridge_tournament.core.mapping.MovementMapper.fromDto(restored);
        var selector = new AverageBoardSelector(IntStream.rangeClosed(1, restored.roundsCount() * 2).boxed().toList(), restored.roundsCount());
        List<TournamentNode> nodes = movement.scheduleTournament(selector, pairs, UUID.randomUUID());
        assertEquals(restored.roundsCount() * pairCount / 2, nodes.size());
        for (int i = 0; i < nodes.size(); i++) {
            MovementBodyNode expected = original.body().get(i);
            TournamentNode actual = nodes.get(i);
            assertEquals(pairs.get(expected.ns() - 1), actual.ns());
            assertEquals(pairs.get(expected.ew() - 1), actual.ew());
            assertEquals(List.of(expected.boardSetNumber() * 2 - 1, expected.boardSetNumber() * 2), actual.boards());
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {6, 8, 10})
    public void validMovementsAssignEachBoardSetOncePerPair(int pairCount) throws Exception {
        MovementDto dto = readMovement(pairCount);
        new MovementValidator().validate(dto.body());
        List<PairDto> pairs = pairs(pairCount);
        Movement movement = thor.bridge_tournament.core.mapping.MovementMapper.fromDto(dto);
        var selector = new AverageBoardSelector(IntStream.rangeClosed(1, dto.roundsCount() * 2).boxed().toList(), dto.roundsCount());
        List<TournamentNode> nodes = movement.scheduleTournament(selector, pairs, UUID.randomUUID());
        for (PairDto pair : pairs) {
            List<Integer> boards = nodes.stream().filter(node -> node.ns().equals(pair) || node.ew().equals(pair))
                    .flatMap(node -> node.boards().stream()).toList();
            assertEquals(dto.roundsCount() * 2, boards.size());
            assertEquals(boards.size(), new HashSet<>(boards).size());
        }
    }

    @Test
    public void elevenPairsMoveOnlyTheLastTableToTheByeWithoutChangingTheTemplate() throws Exception {
        MovementDto dto = readMovement(Path.of("movements", "howell", "howell-p12-r08.json"));
        Movement movement = thor.bridge_tournament.core.mapping.MovementMapper.fromDto(dto);
        var selector = new AverageBoardSelector(IntStream.rangeClosed(1, 24).boxed().toList(), 8);
        List<PairDto> full = pairs(12);
        UUID tournament = UUID.randomUUID();
        List<TournamentNode> compact = movement.scheduleTournament(selector, full.subList(0, 11), tournament);
        List<TournamentNode> original = movement.scheduleTournament(selector, full, tournament);
        assertEquals(48, original.size());
        assertEquals(40, compact.size());
        List<Integer> destinations = List.of(4, 4, 4, 5, 6, 1, 2, 3);
        for (int i = 0; i < original.size(); i++) {
            TournamentNode node = original.get(i);
            assertEquals(i % 6, node.table());
            if (node.ns().equals(full.getLast()) || node.ew().equals(full.getLast())) continue;
            int destination = node.table() == 5 ? destinations.get(node.round() - 1) - 1 : node.table();
            assertTrue(compact.contains(new TournamentNode(null, tournament, node.round(), destination,
                    node.boards(), node.ns(), node.ew())));
        }
    }

    @Test
    public void oddPairCountSkipsOnlyMeetingsWithTheAbsentPair() throws Exception {
        MovementDto dto = readMovement(6);
        Movement movement = thor.bridge_tournament.core.mapping.MovementMapper.fromDto(dto);
        var selector = new AverageBoardSelector(IntStream.rangeClosed(1, 8).boxed().toList(), 4);
        List<PairDto> pairs = pairs(5);
        List<TournamentNode> nodes = movement.scheduleTournament(selector, pairs, UUID.randomUUID());
        assertEquals(8, nodes.size());
        assertTrue(nodes.stream().allMatch(node -> pairs.contains(node.ns()) && pairs.contains(node.ew())));
    }

    @Test
    public void rejectsZeroBasedBoardSetNumbers() {
        assertThrows(DomainValidationException.class, () -> new Movement(MovementType.HOWELL, 2, 1,
                List.of(new MovementBodyNode(1, 2, 0, 1, 0))));
    }

    @Test
    public void rejectsIncompleteRoundsSelfMatchesOddTemplatesAndWrongTableOrder() {
        assertThrows(DomainValidationException.class, () -> new Movement(MovementType.HOWELL, 4, 1,
                List.of(new MovementBodyNode(1, 2, 1, 1, 0))));
        assertThrows(DomainValidationException.class, () -> new Movement(MovementType.HOWELL, 2, 1,
                List.of(new MovementBodyNode(1, 1, 1, 1, 0))));
        assertThrows(DomainValidationException.class, () -> new Movement(MovementType.HOWELL, 3, 1,
                List.of(new MovementBodyNode(1, 2, 1, 1, 0))));
        assertThrows(DomainValidationException.class, () -> new Movement(MovementType.HOWELL, 2, 1,
                List.of(new MovementBodyNode(1, 2, 1, 1, 1))));
    }

    @Test
    public void teamPairsCanPlayOnSeparateRoundsWithTheSameBoardSet() {
        Movement movement = new Movement(MovementType.TEAM_ROUND_ROBIN, 4, 2, List.of(
                new MovementBodyNode(1, 4, 1, 1, 0), new MovementBodyNode(3, 2, 1, 2, 1)));
        assertEquals(1, movement.getBoardSetCount());
        List<TournamentNode> fixtures = movement.scheduleTournament(
                new AverageBoardSelector(List.of(1, 2, 3), 1), pairs(4), UUID.randomUUID());
        assertEquals(List.of(1, 2), fixtures.stream().map(TournamentNode::round).toList());
        assertTrue(fixtures.stream().allMatch(node -> node.boards().equals(List.of(1, 2, 3))));
    }

    @Test
    public void cannotScheduleOneRealPairOrCreateEmptyBoardSets() {
        var movement = new Movement(MovementType.HOWELL, 2, 1, List.of(new MovementBodyNode(1, 2, 1, 1, 0)));
        assertThrows(TournamentParticipationException.class, () -> movement.scheduleTournament(
                new AverageBoardSelector(List.of(1), 1), pairs(1), UUID.randomUUID()));
        assertThrows(DomainValidationException.class, () -> new AverageBoardSelector(List.of(1), 2));
    }

    private List<PairDto> pairs(int count) {
        return IntStream.range(0, count).mapToObj(i -> new PairDto(UUID.randomUUID(), null, null)).toList();
    }

    private MovementDto readMovement(int pairs) throws Exception {
        return readMovement(Path.of("movements", "howell" + pairs + ".json"));
    }

    private MovementDto readMovement(Path path) throws Exception {
        JsonNode json = new ObjectMapper().readTree(path.toFile());
        int pairs = json.get("pairs").asInt();
        List<MovementBodyNode> body = new ArrayList<>();
        for (int i = 0; i < json.get("body").size(); i++) {
            JsonNode node = json.get("body").get(i);
            body.add(new MovementBodyNode(node.get(0).asInt(), node.get(1).asInt(), node.get(2).asInt(), i / (pairs / 2) + 1, i % (pairs / 2)));
        }
        return new MovementDto(json.get("type").asText(), json.get("rounds").asInt(), pairs, body);
    }
}
