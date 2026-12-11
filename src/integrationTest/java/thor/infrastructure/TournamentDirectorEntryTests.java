package thor.infrastructure;

import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.ParameterizedTest;
import jakarta.persistence.EntityManager;
import org.springframework.beans.factory.annotation.Autowired;
import thor.bridge_tournament.core.domain.CurrentTournamentManager;
import thor.bridge_tournament.core.domain.board.PairSide;
import thor.bridge_tournament.core.domain.tournament.TournamentNode;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.exception.BoardEntryStateException;
import thor.bridge_tournament.core.exception.BoardWithdrawalConfirmationRequiredException;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.exception.TournamentAccessException;
import thor.bridge_tournament.core.exception.TournamentStateException;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.board.RawBoardEntry;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.board.PairBoardResult;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentDto;
import thor.bridge_tournament.core.port.input.BoardEntryService;
import thor.bridge_tournament.core.port.input.MovementService;
import thor.bridge_tournament.core.port.input.TournamentBoardEntryService;
import thor.bridge_tournament.core.port.input.TournamentEntryOptionsService;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.input.UserService;
import thor.bridge_tournament.core.port.output.repository.BoardEntryRepository;
import thor.bridge_tournament.core.port.output.repository.BoardRepository;
import thor.bridge_tournament.core.port.output.repository.TournamentNodeRepository;
import thor.bridge_tournament.core.port.output.repository.TournamentRepository;

import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

@InfrastructureTest(properties = "spring.datasource.url=jdbc:tc:postgresql:15-alpine:///director_entries")
public class TournamentDirectorEntryTests {
    @Autowired private UserService users;
    @Autowired private TournamentService tournaments;
    @Autowired private TournamentBoardEntryService service;
    @Autowired private TournamentEntryOptionsService options;
    @Autowired private MovementService movements;
    @Autowired private BoardEntryService standalone;
    @Autowired private BoardRepository boards;
    @Autowired private CurrentTournamentManager current;
    @Autowired private TournamentNodeRepository nodes;
    @Autowired private TournamentRepository tournamentRepository;
    @Autowired private BoardEntryRepository entries;
    @Autowired private EntityManager entityManager;

    @ParameterizedTest
    @ValueSource(strings = {"IMP", "MP"})
    public void directorCanCorrectPlayerAndWriteSameBoardElsewhereWithoutCollisions(String countType) {
        UUID td = users.register(new UserDto(null, "director", "Имя", "Фамилия", 5d));
        tournaments.createTournament(td, 2, countType, "Director entries", 1, true);
        UUID tournamentId = current.getByTd(td).getUuid();
        List<UUID> players = IntStream.rangeClosed(1, 8)
                .mapToObj(i -> users.register(new UserDto(null, "p" + i, "Имя", "Фамилия", 5d))).toList();
        for (int i = 0; i < 8; i += 2) {
            tournaments.addPair(td, players.get(i), players.get(i + 1));
        }
        List<PairDto> pairs = tournaments.getAllPlayers(td).pairs();
        PairDto ns = pairs.get(0), ew = pairs.get(1), otherNs = pairs.get(2), otherEw = pairs.get(3);
        nodes.addNodes(List.of(
                new TournamentNode(null, tournamentId, 1, 0, List.of(1), ns, ew),
                new TournamentNode(null, tournamentId, 1, 1, List.of(1), otherNs, otherEw)));
        int boardId = boards.findByTournament(tournamentId, 1).orElseThrow().id();
        assertThrows(TournamentStateException.class, () -> service.addTournamentBoardEntryByTd(td, 1,
                new RawBoardEntry("pass", null, null, 0), ns.firstPlayer().id(), ew.firstPlayer().id()));
        TournamentDto tournament = tournamentRepository.getById(tournamentId);
        tournamentRepository.save(new TournamentDto(tournamentId, td, tournament.tds(), tournament.countType(), 2, 1, tournament.name(), TournamentStatus.STARTED, true));
        var original = new RawBoardEntry("4S", "N", "CK", 0);
        UUID standaloneId = standalone.addBoardEntryImps(td, boardId, original, 0d).entryId();
        PairBoardResult playerEntry = service.addTournamentBoardEntryForPlayer(ns.firstPlayer().id(), 1, original, null);
        PairBoardResult corrected = service.addTournamentBoardEntryByTd(td, 1, new RawBoardEntry("3NT", "W", "H2", 1),
                ew.secondPlayer().id(), ns.secondPlayer().id());
        PairBoardResult other = service.addTournamentBoardEntryByTd(td, 1, new RawBoardEntry("pass", null, null, 0),
                otherNs.firstPlayer().id(), otherEw.firstPlayer().id());
        entityManager.flush();
        entityManager.clear();

        assertEquals(playerEntry.entryId(), corrected.entryId());
        assertNotEquals(corrected.entryId(), other.entryId());
        assertEquals(2, entries.findByTournamentId(tournamentId).size());
        assertEquals(3, entries.findByBoardId(boardId).size());
        assertEquals(standaloneId, entries.getEntryId(td, boardId).orElseThrow());
        assertEquals(2, other.protocol().size());
        TournamentNode node = nodes.findNode(ns.firstPlayer().id(), tournamentId, 1).orElseThrow();
        BoardEntryDto stored = entries.findByMeeting(node.id(), boardId).orElseThrow();
        assertEquals(td, stored.writer().id());
        assertEquals("3NT", stored.contract());
        assertEquals(ns, stored.ns());
        assertEquals(ew, stored.ew());
        assertTrue(nodes.getDealsNotPlayed(node.id()).isEmpty());
        assertThrows(BoardEntryStateException.class, () -> service.addTournamentBoardEntryForPlayer(ns.firstPlayer().id(), 1, original, null));
        assertThrows(BoardEntryStateException.class, () -> service.addTournamentBoardEntryByTd(td, 1, original,
                ns.firstPlayer().id(), otherEw.firstPlayer().id()));
        assertThrows(DomainValidationException.class, () -> service.addTournamentBoardEntryByTd(td, 1, original,
                ns.firstPlayer().id(), ns.secondPlayer().id()));
        current.getCurrentTournamentRepository().switchTd(tournamentId, ns.firstPlayer().id());
        assertThrows(TournamentAccessException.class, () -> service.addTournamentBoardEntryByTd(ns.firstPlayer().id(), 1, original,
                ns.firstPlayer().id(), ew.firstPlayer().id()));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void manualEntryAcceptsEitherAuthorOnlyOnBoardsFreeForBothPairs(boolean scheduledAuthor) {
        List<UUID> players = IntStream.range(0, 9)
                .mapToObj(index -> users.register(new UserDto(null, null, "Игрок", "Номер" + index, 5d))).toList();
        UUID td = players.get(0);
        tournaments.createTournament(td, 2, "MP", "Свободные встречи", 1, true);
        TournamentDto tournament = tournamentRepository.getById(current.getByTd(td).getUuid());
        UUID tournamentId = tournament.id();
        tournaments.addPair(td, players.get(1), players.get(2));
        tournaments.addPair(td, players.get(3), players.get(4));
        List<PairDto> scheduled = tournaments.getAllPlayers(td).pairs();
        nodes.addNodes(List.of(new TournamentNode(null, tournamentId, 1, 0, List.of(1), scheduled.getFirst(), scheduled.getLast())));
        tournamentRepository.save(new TournamentDto(tournamentId, td, tournament.tds(), tournament.countType(), 2, 1,
                tournament.name(), TournamentStatus.STARTED, true));
        UUID scheduledPlayer = players.get(1);
        UUID latePlayer = players.get(5);
        UUID otherLate = players.get(7);
        tournaments.joinTournament(tournamentId, latePlayer, players.get(6));
        tournaments.setPreliminaryResultsStatus(td);
        tournaments.joinTournament(tournamentId, otherLate, players.get(8));

        assertTrue(tournaments.getBoardEntryContext(scheduledPlayer).withMovement());
        assertFalse(tournaments.getBoardEntryContext(latePlayer).withMovement());
        assertEquals(1, options.getAvailableOpponents(latePlayer, 1).size());
        UUID author = scheduledAuthor ? scheduledPlayer : latePlayer;
        UUID opponent = scheduledAuthor ? latePlayer : scheduledPlayer;
        var pass = new RawBoardEntry("pass", null, null, 0);
        assertEquals(BoardEntryStateException.Reason.SCHEDULE_CONFLICT, assertThrows(BoardEntryStateException.class,
                () -> service.addTournamentBoardEntryOutsideMovement(author, 1, pass, opponent, PairSide.NS)).getReason());
        assertFalse(options.getAvailableOpponentsOutsideMovement(author, 1).stream()
                .anyMatch(pair -> pair.firstPlayer().id().equals(opponent) || pair.secondPlayer().id().equals(opponent)));
        assertEquals(1, nodes.findByBoardNumber(tournamentId, 1).size());

        PairBoardResult saved = service.addTournamentBoardEntryOutsideMovement(author, 2, pass, opponent, PairSide.NS);
        TournamentNode extra = nodes.findNode(latePlayer, tournamentId, 2).orElseThrow();
        assertEquals(0, extra.round());
        assertTrue(movements.getMovementCard(latePlayer).isEmpty());
        assertEquals(List.of(1), movements.getMovementNextRound(scheduledPlayer).dealsNotPlayed());
        BoardWithdrawalConfirmationRequiredException withdrawal = assertThrows(BoardWithdrawalConfirmationRequiredException.class,
                () -> movements.withdrawBoard(td, latePlayer, 2));
        assertFalse(withdrawal.isScheduled());
        service.addTournamentBoardEntryForPlayer(latePlayer, 1, pass, otherLate, PairSide.EW);
        assertEquals(2, nodes.findByBoardNumber(tournamentId, 1).size());

        tournaments.finishTournament(td);
        assertTrue(options.getDirectorEntryContext(td).correctionOnly());
        assertEquals(List.of(extra.ew()), options.getAvailablePairsByTd(td, 2, author));
        assertEquals(saved.entryId(), service.addTournamentBoardEntryByTd(td, 2, pass, opponent, author).entryId());
        assertThrows(TournamentStateException.class, () -> service.addTournamentBoardEntryByTd(td, 1, pass,
                scheduled.getFirst().firstPlayer().id(), scheduled.getLast().firstPlayer().id()));
    }
}
