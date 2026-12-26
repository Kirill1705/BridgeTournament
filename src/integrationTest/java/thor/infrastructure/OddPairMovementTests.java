package thor.infrastructure;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import thor.bridge_tournament.core.domain.CurrentTournamentManager;
import thor.bridge_tournament.core.domain.movement.MovementBodyNode;
import thor.bridge_tournament.core.domain.movement.ScheduledBoard;
import thor.bridge_tournament.core.domain.board.BoardEntryStatus;
import thor.bridge_tournament.core.domain.board.PairSide;
import thor.bridge_tournament.core.domain.settings.SettingKey;
import thor.bridge_tournament.core.domain.tournament.TournamentNode;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.exception.BoardEntryStateException;
import thor.bridge_tournament.core.exception.BoardWithdrawalConfirmationRequiredException;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.exception.MovementNotFoundException;
import thor.bridge_tournament.core.exception.TournamentAccessException;
import thor.bridge_tournament.core.exception.TournamentNotFoundException;
import thor.bridge_tournament.core.exception.TournamentParticipationException;
import thor.bridge_tournament.core.exception.TournamentStateException;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.board.RawBoardEntry;
import thor.bridge_tournament.core.port.dto.board.BoardEntryConfirmationOutcome;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.board.PairBoardResult;
import thor.bridge_tournament.core.port.dto.movement.MovementDto;
import thor.bridge_tournament.core.port.dto.movement.PairMovementEntryDto;
import thor.bridge_tournament.core.port.dto.movement.PairMovementNextRoundInfo;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentProtocolDto;
import thor.bridge_tournament.core.port.dto.tournament_result.TournamentResultsDto;
import thor.bridge_tournament.core.port.input.*;
import thor.bridge_tournament.core.port.output.ConfirmationSender;
import thor.bridge_tournament.core.port.output.repository.CurrentTournamentRepository;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Collectors;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.verifyNoInteractions;

@InfrastructureTest(properties = "spring.datasource.url=jdbc:tc:postgresql:15-alpine:///odd_pair_movements")
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
public class OddPairMovementTests {
    @Autowired private TournamentService tournaments;
    @Autowired private MovementService movements;
    @Autowired private TournamentScheduleService scheduling;
    @Autowired private UserService users;
    @Autowired private TournamentBoardEntryService entries;
    @Autowired private UserSettingsService settings;
    @Autowired private BoardEntryConfirmationService approvals;
    @Autowired private TournamentResultService results;
    @Autowired private BoardService boards;
    @Autowired private CurrentTournamentManager current;
    @Autowired private CurrentTournamentRepository pointers;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private ConfirmationSender confirmations;

    @Test
    public void previewAndStoredScheduleUseFiveTablesAndReapplyingKeepsTheRecordedResult() throws Exception {
        UUID director = user();
        tournaments.createTournament(director, "IMP", "Одиннадцать пар");
        UUID tournament = current.getByTd(director).getUuid();
        for (int i = 0; i < 11; i++) tournaments.addPair(director, user(), user());
        String title = "Восемь туров";
        movements.addMovementTemplate(director, title, readMovement(12, 8));
        UUID template = scheduling.templates(director, tournament, 24).stream()
                .filter(option -> title.equals(option.description())).findFirst().orElseThrow().id();
        TournamentScheduleService.Edit plan = scheduling.planTemplate(director, tournament, 24, template);
        assertEquals(120, plan.additions().size());
        assertTrue(plan.additions().stream().allMatch(slot -> slot.table() >= 0 && slot.table() < 5));
        scheduling.apply(director, plan, false);
        tournaments.startTournament(director, tournament);
        List<ScheduledBoard> rows = scheduling.schedule(director).boards();
        assertEquals(Set.copyOf(plan.additions()), rows.stream().map(ScheduledBoard::placement).collect(Collectors.toSet()));
        ScheduledBoard moved = rows.stream().filter(row -> row.placement().round() == 1
                && row.placement().board() == 16).findFirst().orElseThrow();
        assertEquals(3, moved.placement().table());
        entries.addTournamentBoardEntryByTd(director, 16, new RawBoardEntry("pass", null, null, 0),
                moved.players().get(0), moved.players().get(2));
        List<ScheduledBoard> recorded = scheduling.schedule(director).boards();
        TournamentScheduleService.Edit repeat = scheduling.planTemplate(director, tournament, 24, template);
        assertTrue(repeat.additions().isEmpty());
        assertTrue(repeat.conflicts().isEmpty());
        scheduling.apply(director, repeat, false);
        assertEquals(recorded, scheduling.schedule(director).boards());
    }

    @ParameterizedTest
    @CsvSource({"5,IMP", "5,MP", "7,IMP", "7,MP"})
    public void entireOddTournamentCanBePlayedWithCorrectCardsAndNextRoundAfterEverySubmission(int pairCount, String countType) throws Exception {
        int rounds = pairCount == 5 ? 4 : 7;
        int boardCount = rounds * 2 + 1; // Unequal board sets: [1,2,3], [4,5], [6,7], ...
        UUID td = user();
        tournaments.createTournament(td, boardCount, countType, "Нечётное число пар и сдач", rounds, true);
        UUID tournament = current.getByTd(td).getUuid();
        for (int i = 0; i < pairCount; i++) tournaments.addPair(td, user(), user());
        List<PairDto> pairs = tournaments.getAllPlayers(td).pairs();
        MovementDto movement = readMovement(pairCount + 1, rounds);
        movements.addMovement(movement);
        List<TournamentNode> games = expectedGames(movement, pairs, tournament);
        Map<UUID, List<PairMovementEntryDto>> cards = expectedCards(games, pairs, rounds);
        var played = new LinkedHashMap<PlayedBoard, UUID>();
        cards.keySet().forEach(player -> {
            settings.setSetting(player, SettingKey.REQUEST_RESULT_CONFIRMATION.name(), "true");
            assertThrows(TournamentStateException.class, () -> movements.getMovementNextRound(player));
        });
        boards.addBoard(999); // Board IDs must not be mistaken for board numbers.
        long usersBefore = count("users");
        long pairsBefore = count("pairs");

        tournaments.startTournament(td);

        assertEquals(usersBefore, count("users"));
        assertEquals(pairsBefore, count("pairs"));
        assertEquals(games.size(), jdbc.queryForObject(
                "SELECT count(*) FROM tournament_nodes WHERE tournament_id = ?", Integer.class, tournament));
        assertTrue(cards.values().stream().anyMatch(card -> card.getFirst().isRest()));
        assertTrue(cards.values().stream().anyMatch(card -> card.getLast().isRest()));
        assertTrue(cards.values().stream().anyMatch(card -> card.subList(1, rounds - 1).stream().anyMatch(PairMovementEntryDto::isRest)));
        assertProgress(cards, played);
        cards.keySet().forEach(player -> {
            assertThrows(TournamentAccessException.class, () -> results.getResults(player));
            assertThrows(TournamentAccessException.class, () -> results.getProtocols(player));
        });
        var raw = new RawBoardEntry("4S", "N", "cK", 0);
        for (TournamentNode game : games) {
            if (game.round() == rounds / 2 + 1 && current.getByTd(td).getStatus() == TournamentStatus.STARTED) {
                tournaments.setPreliminaryResultsStatus(td);
                assertReports(td, boardCount, played);
                // A director's correction must preserve the completed meeting and its entry ID.
                TournamentNode firstGame = games.getFirst();
                var key = new PlayedBoard(firstGame.round(), firstGame.table(), firstGame.boards().getFirst());
                PairBoardResult corrected = entries.addTournamentBoardEntryByTd(td, key.board(), raw,
                        firstGame.ns().firstPlayer().id(), firstGame.ew().secondPlayer().id());
                assertEquals(played.get(key), corrected.entryId());
                assertEquals(BoardEntryStatus.APPROVED, corrected.status());
                assertProgress(cards, played);
                assertPublishedReports(td, cards.keySet());
            }
            List<UserDto> seats = List.of(game.ns().firstPlayer(), game.ns().secondPlayer(), game.ew().firstPlayer(), game.ew().secondPlayer());
            for (int board : game.boards()) {
                UUID writer = seats.get((board + game.round() + game.table()) % seats.size()).id();
                PairDto opponents = game.ns().firstPlayer().id().equals(writer) || game.ns().secondPlayer().id().equals(writer) ? game.ew() : game.ns();
                PairBoardResult draft = entries.addTournamentBoardEntryForPlayer(writer, board, raw, null);
                assertEquals(BoardEntryStatus.DRAFT, draft.status());
                assertEquals(writer, draft.entry().writer().id());
                assertEquals(game.ns(), draft.entry().ns());
                assertEquals(game.ew(), draft.entry().ew());
                assertProgress(cards, played); // DRAFT must not advance either pair, including on the last board.
                assertReports(td, boardCount, played);
                if (played.isEmpty()) {
                    assertEquals(BoardEntryConfirmationOutcome.REJECTED,
                            approvals.reject(opponents.firstPlayer().id(), draft.entryId(), draft.revision()));
                    assertProgress(cards, played);
                    PairBoardResult replacement = entries.addTournamentBoardEntryForPlayer(writer, board, raw, null);
                    assertNotEquals(draft.entryId(), replacement.entryId());
                    draft = replacement;
                }
                assertEquals(BoardEntryConfirmationOutcome.APPROVED,
                        approvals.confirm(opponents.secondPlayer().id(), draft.entryId(), draft.revision()));
                assertEquals(BoardEntryConfirmationOutcome.ALREADY_PROCESSED,
                        approvals.confirm(opponents.firstPlayer().id(), draft.entryId(), draft.revision()));
                played.put(new PlayedBoard(game.round(), game.table(), board), draft.entryId());
                assertProgress(cards, played); // Both seats on both sides advance, other tables stay unchanged.
            }
            cards.forEach((player, card) -> assertEquals(card, movements.getMovementCardByTd(td, player)));
        }
        assertEquals(games.stream().mapToInt(game -> game.boards().size()).sum(), played.size());
        assertReports(td, boardCount, played);
        tournaments.finishTournament(td);
        assertEquals(TournamentStatus.FINISHED, current.getByTd(td).getStatus());
        assertProgress(cards, played);
        TournamentResultsDto finalResults = results.getResults(td);
        assertEquals(pairCount, finalResults.ranks().size());
        assertEquals(pairs.stream().map(PairDto::id).collect(Collectors.toSet()),
                finalResults.ranks().stream().map(rank -> rank.pair().id()).collect(Collectors.toSet()));
        // Identical contracts on a board at all tables give a tie even with unequal numbers of byes.
        assertTrue(finalResults.ranks().stream().allMatch(rank -> rank.rank() == 1
                && rank.points() == (countType.equals("MP") ? 50d : 0d)));
        assertPublishedReports(td, cards.keySet());
        for (UUID player : cards.keySet()) {
            assertThrows(TournamentStateException.class, () -> entries.addTournamentBoardEntryForPlayer(player, 1, raw, null));
        }
        TournamentNode firstGame = games.getFirst();
        int firstBoard = firstGame.boards().getFirst();
        PairBoardResult corrected = entries.addTournamentBoardEntryByTd(td, firstBoard, raw,
                firstGame.ns().firstPlayer().id(), firstGame.ew().secondPlayer().id());
        assertEquals(played.get(new PlayedBoard(firstGame.round(), firstGame.table(), firstBoard)), corrected.entryId());
        assertThrows(TournamentStateException.class, () -> entries.addTournamentBoardEntryByTd(td, firstBoard, raw,
                firstGame.ns().firstPlayer().id(), firstGame.ns().secondPlayer().id()));
        assertReports(td, boardCount, played);
    }

    private void assertProgress(Map<UUID, List<PairMovementEntryDto>> cards, Map<PlayedBoard, UUID> played) {
        cards.forEach((player, card) -> {
            assertEquals(card, movements.getMovementCard(player), "Movement card changed for " + player);
            Optional<PairMovementNextRoundInfo> expected = card.stream().filter(row -> !row.isRest()).map(row -> new PairMovementNextRoundInfo(row,
                    row.boards().stream().filter(board -> !played.containsKey(new PlayedBoard(row.round(), row.table(), board))).toList()))
                    .filter(next -> !next.dealsNotPlayed().isEmpty()).findFirst();
            if (expected.isPresent()) assertEquals(expected.get(), movements.getMovementNextRound(player), "Incorrect next round for " + player);
            else assertThrows(BoardEntryStateException.class, () -> movements.getMovementNextRound(player));
        });
    }

    private void assertReports(UUID td, int boardCount, Map<PlayedBoard, UUID> played) {
        List<TournamentProtocolDto> protocols = results.getProtocols(td);
        assertEquals(IntStream.rangeClosed(1, boardCount).boxed().toList(), protocols.stream().map(protocol -> protocol.board().number()).toList());
        List<BoardEntryDto> entries = protocols.stream().flatMap(protocol -> protocol.protocol().keySet().stream()).toList();
        assertEquals(played.size(), entries.size());
        assertEquals(Set.copyOf(played.values()), entries.stream().map(entry -> entry.id()).collect(Collectors.toSet()));
        assertTrue(entries.stream().allMatch(entry -> entry.status() == BoardEntryStatus.APPROVED));
    }

    private void assertPublishedReports(UUID td, Set<UUID> players) {
        TournamentResultsDto ranks = results.getResults(td);
        List<TournamentProtocolDto> protocols = results.getProtocols(td);
        players.forEach(player -> {
            assertEquals(ranks, results.getResults(player));
            assertEquals(protocols, results.getProtocols(player));
        });
    }

    private List<TournamentNode> expectedGames(MovementDto movement, List<PairDto> pairs, UUID tournament) {
        Map<Integer, Integer> byeTables = movement.body().stream()
                .filter(row -> row.ns() > pairs.size() || row.ew() > pairs.size())
                .collect(Collectors.toMap(MovementBodyNode::roundNumber, MovementBodyNode::tableNumber));
        return movement.body().stream().filter(row -> row.ns() <= pairs.size() && row.ew() <= pairs.size())
                .map(row -> new TournamentNode(null, tournament, row.roundNumber(),
                        row.tableNumber() < pairs.size() / 2 ? row.tableNumber() : byeTables.get(row.roundNumber()),
                        row.boardSetNumber() == 1 ? List.of(1, 2, 3) : List.of(row.boardSetNumber() * 2, row.boardSetNumber() * 2 + 1),
                        pairs.get(row.ns() - 1), pairs.get(row.ew() - 1))).toList();
    }

    private Map<UUID, List<PairMovementEntryDto>> expectedCards(List<TournamentNode> games, List<PairDto> pairs, int rounds) {
        var cards = new HashMap<UUID, List<PairMovementEntryDto>>();
        for (PairDto pair : pairs) {
            List<PairMovementEntryDto> card = IntStream.rangeClosed(1, rounds).mapToObj(round -> games.stream()
                    .filter(game -> game.round() == round && (game.ns().equals(pair) || game.ew().equals(pair)))
                    .map(game -> {
                        boolean northSouth = game.ns().equals(pair);
                        return new PairMovementEntryDto(round, northSouth ? game.ew() : game.ns(), game.table(),
                                game.boards(), northSouth ? PairSide.NS : PairSide.EW);
                    })
                    .findFirst().orElseGet(() -> PairMovementEntryDto.rest(round))).toList();
            cards.put(pair.firstPlayer().id(), card);
            cards.put(pair.secondPlayer().id(), card);
        }
        return cards;
    }

    private record PlayedBoard(int round, int table, int board) {}

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void withdrawnBoardIsPlayedAtTheEndButConfirmedRemovalOfSavedResultNeverReturns(boolean draft) throws Exception {
        UUID td = user();
        tournaments.createTournament(td, 9, "MP", "Снятые сдачи", 4, true);
        UUID tournament = current.getByTd(td).getUuid();
        for (int i = 0; i < 5; i++) tournaments.addPair(td, user(), user());
        List<PairDto> pairs = tournaments.getAllPlayers(td).pairs();
        movements.addMovement(readMovement(6, 4));
        tournaments.startTournament(td);
        assertEquals(Set.copyOf(pairs), Set.copyOf(movements.getPairsForWithdrawal(td)));
        List<TournamentNode> games = expectedGames(readMovement(6, 4), pairs, tournament);
        TournamentNode first = games.getFirst();
        UUID writer = first.ns().firstPlayer().id();
        UUID opponent = first.ew().firstPlayer().id();
        var raw = new RawBoardEntry("4S", "N", "cK", 0);
        if (draft) settings.setSetting(opponent, SettingKey.REQUEST_RESULT_CONFIRMATION.name(), "true");
        PairBoardResult saved = draft ? entries.addTournamentBoardEntryForPlayer(writer, 1, raw, null)
                : entries.addTournamentBoardEntryByTd(td, 1, raw, writer, opponent);
        assertEquals(draft ? BoardEntryStatus.DRAFT : BoardEntryStatus.APPROVED, saved.status());
        assertThrows(BoardEntryStateException.class, () -> movements.withdrawBoard(td, user(), 2));
        assertThrows(TournamentNotFoundException.class, () -> movements.withdrawBoard(writer, writer, 2));

        assertFalse(movements.withdrawBoard(td, writer, 2));
        assertFalse(movements.withdrawBoard(td, opponent, 2)); // Repeating the same deferral is harmless.
        for (PairDto pair : List.of(first.ns(), first.ew())) {
            for (UserDto player : List.of(pair.firstPlayer(), pair.secondPlayer())) {
                PairMovementNextRoundInfo next = movements.getMovementNextRound(player.id());
                assertEquals(first.round(), next.movementEntry().round());
                assertEquals(draft ? List.of(1, 3) : List.of(3), next.dealsNotPlayed());
                assertTrue(next.withdrawnMeetings().isEmpty());
            }
        }
        BoardWithdrawalConfirmationRequiredException warning = assertThrows(BoardWithdrawalConfirmationRequiredException.class,
                () -> movements.withdrawBoard(td, writer, 1));
        assertEquals(saved.entryId(), warning.getEntry().id());
        assertEquals(saved.status(), warning.getEntry().status());
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM board_entries WHERE id = ? AND removed", Integer.class, saved.entryId()));
        assertEquals(List.of(1, 2, 3), movements.getMovementCard(writer).stream()
                .filter(row -> row.round() == first.round()).findFirst().orElseThrow().boards());

        // A correction between the warning and 'yes' must require a new confirmation.
        var correction = new RawBoardEntry("pass", null, null, 0);
        PairBoardResult corrected = draft ? entries.addTournamentBoardEntryForPlayer(writer, 1, correction, null)
                : entries.addTournamentBoardEntryByTd(td, 1, correction, writer, opponent);
        BoardWithdrawalConfirmationRequiredException freshWarning = assertThrows(BoardWithdrawalConfirmationRequiredException.class,
                () -> movements.withdrawBoard(td, writer, 1, warning.getEntry()));
        assertEquals(corrected.entry(), freshWarning.getEntry());
        assertTrue(movements.withdrawBoard(td, writer, 1, freshWarning.getEntry()));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM board_entries WHERE id = ? AND removed", Integer.class, saved.entryId()));
        if (draft) assertEquals(BoardEntryConfirmationOutcome.ALREADY_PROCESSED,
                approvals.confirm(opponent, corrected.entryId(), corrected.revision()));
        // Targeted deletion must preserve the deferred flag on board 2 in the same meeting.
        assertEquals(List.of(3), movements.getMovementNextRound(writer).dealsNotPlayed());
        assertEquals(List.of(2, 3), movements.getMovementCard(writer).stream()
                .filter(row -> row.round() == first.round()).findFirst().orElseThrow().boards());
        assertThrows(BoardEntryStateException.class, () -> movements.withdrawBoard(td, writer, 1));
        assertThrows(BoardEntryStateException.class, () -> entries.addTournamentBoardEntryForPlayer(writer, 1, raw, null));

        for (TournamentNode game : games) {
            for (int board : game.boards()) {
                if (game.equals(first) && board <= 2) continue;
                entries.addTournamentBoardEntryByTd(td, board, raw, game.ns().firstPlayer().id(), game.ew().firstPlayer().id());
                if (game.equals(first)) assertTrue(movements.getMovementNextRound(writer).movementEntry().round() > first.round());
            }
        }
        tournaments.setPreliminaryResultsStatus(td);
        assertFalse(movements.withdrawBoard(td, writer, 2)); // Also available in PRELIMINARY_RESULTS.
        Set<UUID> affected = Set.of(first.ns().firstPlayer().id(), first.ns().secondPlayer().id(),
                first.ew().firstPlayer().id(), first.ew().secondPlayer().id());
        for (PairDto pair : pairs) {
            for (UserDto player : List.of(pair.firstPlayer(), pair.secondPlayer())) {
                if (!affected.contains(player.id())) {
                    assertThrows(BoardEntryStateException.class, () -> movements.getMovementNextRound(player.id()));
                    continue;
                }
                PairMovementNextRoundInfo next = movements.getMovementNextRound(player.id());
                assertNull(next.movementEntry());
                assertEquals(List.of(2), next.dealsNotPlayed());
                boolean northSouth = pair.equals(first.ns());
                assertEquals(List.of(new PairMovementEntryDto(first.round(), northSouth ? first.ew() : first.ns(),
                        first.table(), List.of(2), northSouth ? PairSide.NS : PairSide.EW)), next.withdrawnMeetings());
            }
        }
        List<BoardEntryDto> remainingEntries = results.getProtocols(td).stream().flatMap(protocol -> protocol.protocol().keySet().stream()).toList();
        assertEquals(games.stream().mapToInt(game -> game.boards().size()).sum() - 2, remainingEntries.size());
        assertTrue(remainingEntries.stream().noneMatch(entry -> entry.id().equals(saved.entryId())));

        PairBoardResult replay = entries.addTournamentBoardEntryForPlayer(writer, 2, raw, null);
        if (draft) {
            assertEquals(BoardEntryStatus.DRAFT, replay.status());
            assertEquals(List.of(2), movements.getMovementNextRound(writer).dealsNotPlayed());
            approvals.confirm(opponent, replay.entryId(), replay.revision());
        }
        affected.forEach(player -> assertThrows(BoardEntryStateException.class, () -> movements.getMovementNextRound(player)));
        tournaments.finishTournament(td);
        assertThrows(TournamentStateException.class, () -> movements.getPairsForWithdrawal(td));
        assertThrows(TournamentStateException.class, () -> movements.withdrawBoard(td, writer, 3));
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 7})
    public void failedStartPreservesPreviouslyFormedPairsBoardsAndWaitingPlayerWithoutExclusionNotice(int waitingCount) {
        UUID td = user();
        tournaments.createTournament(td, 4, "IMP", "Нет подходящего движения", 2, true);
        UUID tournament = current.getByTd(td).getUuid();
        List<Integer> boardsBefore = jdbc.queryForList("SELECT board_id FROM tournament_boards WHERE tournament_id = ? ORDER BY board_id", Integer.class, tournament);
        var waiting = new ArrayList<UUID>();
        for (int i = 0; i < waitingCount; i++) {
            UUID player = user();
            waiting.add(player);
            tournaments.addPlayer(td, player);
        }
        long pairsBefore = count("pairs");
        if (waitingCount == 1) assertThrows(TournamentParticipationException.class, () -> tournaments.startTournament(td));
        else assertThrows(MovementNotFoundException.class, () -> tournaments.startTournament(td));
        assertEquals(TournamentStatus.CREATED, current.getByTd(td).getStatus());
        assertEquals(pairsBefore, count("pairs"));
        assertEquals(waitingCount / 2, tournaments.getAllPlayers(td).pairs().size());
        assertEquals(1, tournaments.getAllPlayers(td).playersWithOutPair().size());
        waiting.forEach(player -> assertEquals(tournament, pointers.getTournamentIdByPlayer(player).orElseThrow()));
        assertEquals(boardsBefore, jdbc.queryForList("SELECT board_id FROM tournament_boards WHERE tournament_id = ? ORDER BY board_id", Integer.class, tournament));
        verifyNoInteractions(confirmations);
    }

    private UUID user() { return users.register(new UserDto(null, null, "Иван", "Иванов", 5d)); }

    private long count(String table) { return jdbc.queryForObject("SELECT count(*) FROM " + table, Long.class); }

    private MovementDto readMovement(int pairs, int rounds) throws Exception {
        JsonNode json = new ObjectMapper().readTree(Path.of("movements", "howell",
                "howell-p%02d-r%02d.json".formatted(pairs, rounds)).toFile());
        var body = new ArrayList<MovementBodyNode>();
        for (int i = 0; i < json.get("body").size(); i++) {
            JsonNode row = json.get("body").get(i);
            body.add(new MovementBodyNode(row.get(0).asInt(), row.get(1).asInt(), row.get(2).asInt(),
                    i / (pairs / 2) + 1, i % (pairs / 2)));
        }
        return new MovementDto("howell", rounds, pairs, body);
    }
}
