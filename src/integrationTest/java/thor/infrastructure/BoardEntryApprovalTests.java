package thor.infrastructure;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import thor.bridge_tournament.core.domain.board.BoardEntryStatus;
import thor.bridge_tournament.core.domain.board.PairSide;
import thor.bridge_tournament.core.domain.settings.SettingKey;
import thor.bridge_tournament.core.exception.BoardEntryStateException;
import thor.bridge_tournament.core.exception.LastBoardEntryNotFoundException;
import thor.bridge_tournament.core.exception.TournamentAccessException;
import thor.bridge_tournament.core.exception.TournamentEntryConflictException;
import thor.bridge_tournament.core.exception.TournamentParticipationException;
import thor.bridge_tournament.core.exception.TournamentStateException;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.board.*;
import thor.bridge_tournament.core.port.dto.board.BoardEntryConfirmationOutcome;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.board.BoardEntryEditDto;
import thor.bridge_tournament.core.port.dto.board.PairBoardResult;
import thor.bridge_tournament.core.port.input.*;
import thor.bridge_tournament.core.port.output.BoardResultSender;
import thor.bridge_tournament.core.port.output.TransactionalManager;
import thor.bridge_tournament.core.port.output.repository.BoardEntryRepository;
import thor.bridge_tournament.core.port.output.repository.CurrentTournamentRepository;
import thor.bridge_tournament.core.port.output.repository.TournamentRepository;
import thor.bridge_tournament.core.port.output.repository.TournamentNodeRepository;

import javax.sql.DataSource;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@InfrastructureTest
@Transactional(propagation = Propagation.NOT_SUPPORTED)
public class BoardEntryApprovalTests {
    @Autowired private UserService users;
    @Autowired private UserSettingsService settings;
    @Autowired private TournamentService tournaments;
    @Autowired private TournamentBoardEntryService entries;
    @Autowired private BoardEntryService standalone;
    @Autowired private BoardService boards;
    @Autowired private BoardEntryConfirmationService confirmations;
    @Autowired private BoardEntryEditService edits;
    @Autowired private TournamentEntryOptionsService options;
    @Autowired private TournamentResultService results;
    @Autowired private CurrentTournamentRepository current;
    @Autowired private BoardEntryRepository entryRepository;
    @Autowired private TournamentRepository tournamentRepository;
    @Autowired private TournamentNodeRepository nodes;
    @Autowired private TransactionalManager transactions;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private DataSource dataSource;
    @Autowired private BoardResultSender sender;
    private final List<UUID> userIds = new ArrayList<>();
    private final Set<UUID> standaloneEntries = new HashSet<>();
    private final Set<Integer> standaloneBoards = new HashSet<>();
    private UUID td;
    private UUID north;
    private UUID south;
    private UUID east;
    private UUID west;
    private UUID tournamentId;
    private final RawBoardEntry raw = new RawBoardEntry("4S", "N", "cK", 0);

    @BeforeEach
    public void createFreeTournament() {
        td = user();
        north = user();
        south = user();
        east = user();
        west = user();
        tournaments.createTournament(td, null, "MP", "Approval " + UUID.randomUUID(), null, false);
        tournamentId = current.getTournamentIdByTd(td).orElseThrow();
        tournaments.addPair(td, north, south);
        tournaments.addPair(td, east, west);
        tournaments.startTournament(td);
        clearInvocations(sender);
    }

    @ParameterizedTest
    @CsvSource({"NS,true,true", "EW,true,true", "NS,false,true", "EW,false,true", "NS,true,false", "EW,true,false"})
    public void playerReplacementTransfersDraftAuthorshipAndPreservesConfirmationButtons(PairSide side, boolean replaceWriter, boolean approve) {
        setting(east, SettingKey.REQUEST_RESULT_CONFIRMATION, true);
        setting(south, SettingKey.REQUEST_RESULT_CONFIRMATION, true);
        UUID writer = side == PairSide.NS ? north : west;
        UUID confirmer = side == PairSide.NS ? east : south;
        PairBoardResult draft = entries.addTournamentBoardEntryForPlayer(writer, 1, raw, confirmer, side);
        assertEquals(BoardEntryStatus.DRAFT, draft.status());
        setting(confirmer, SettingKey.REQUEST_RESULT_CONFIRMATION, false);
        PairBoardResult approved = entries.addTournamentBoardEntryForPlayer(writer, 2, raw, confirmer, side);
        assertEquals(BoardEntryStatus.APPROVED, approved.status());
        setting(confirmer, SettingKey.REQUEST_RESULT_CONFIRMATION, true);
        UUID replacement = user();
        setting(replacement, SettingKey.REQUEST_RESULT_CONFIRMATION, true);
        clearInvocations(sender);
        tournaments.changePlayer(td, replaceWriter ? writer : confirmer, replacement);
        BoardEntryDto inherited = transactions.executeTransactional(() -> entryRepository.findByIdForUpdate(draft.entryId()).orElseThrow());
        assertEquals(BoardEntryStatus.DRAFT, inherited.status());
        UUID expectedWriter = replaceWriter ? replacement : writer;
        assertEquals(expectedWriter, inherited.writer().id());
        assertEquals(draft.revision(), inherited.revision());
        assertEquals(draft.entry().ns().id(), inherited.ns().id());
        assertEquals(draft.entry().ew().id(), inherited.ew().id());
        assertEquals(writer, transactions.executeTransactional(() -> entryRepository.findByIdForUpdate(approved.entryId()).orElseThrow()).writer().id());
        assertThrows(TournamentAccessException.class, () -> confirmations.confirm(replaceWriter ? writer : confirmer, draft.entryId(), draft.revision()));
        if (replaceWriter) {
            assertThrows(TournamentParticipationException.class, () -> edits.getLastEntry(writer));
            verify(sender, never()).requestConfirmation(any(), any());
        } else {
            verify(sender).requestConfirmation(eq(replacement), argThat(result -> result.entryId().equals(draft.entryId())));
        }
        if (!approve) {
            assertEquals(BoardEntryConfirmationOutcome.REJECTED, confirmations.reject(confirmer, draft.entryId(), draft.revision()));
            verify(sender).sendRejection(eq(expectedWriter), argThat(entry -> entry.id().equals(draft.entryId())));
            verify(sender, never()).sendRejection(eq(writer), any());
            verify(sender, never()).sendProtocol(any(), any(), anyBoolean());
            return;
        }
        assertEquals(BoardEntryConfirmationOutcome.APPROVED,
                confirmations.confirm(replaceWriter ? confirmer : replacement, draft.entryId(), draft.revision()));
        ArgumentCaptor<PairBoardResult> sent = ArgumentCaptor.forClass(PairBoardResult.class);
        verify(sender).sendProtocol(eq(expectedWriter), sent.capture(), eq(false));
        assertEquals(expectedWriter, sent.getValue().entry().writer().id());
        assertEquals(BoardEntryStatus.APPROVED, sent.getValue().status());
        if (replaceWriter) {
            verify(sender, never()).sendProtocol(eq(writer), any(), anyBoolean());
        }
    }

    @Test
    public void directorReplacementSoftDeletesDraftAndMakesItsOldConfirmationButtonsHarmless() {
        setting(east, SettingKey.REQUEST_RESULT_CONFIRMATION, true);
        PairBoardResult draft = write();
        UUID firstNewOpponent = user();
        UUID secondNewOpponent = user();
        tournaments.addPair(td, firstNewOpponent, secondNewOpponent);
        TournamentEntryConflictException conflict = assertThrows(TournamentEntryConflictException.class, () -> entries.addTournamentBoardEntryByTd(
                td, 1, raw, north, firstNewOpponent));
        clearInvocations(sender);
        PairBoardResult replacement = entries.addTournamentBoardEntryByTd(td, 1, raw, north, firstNewOpponent, conflict.getConflicts());
        assertEquals(BoardEntryStatus.APPROVED, replacement.status());
        assertEquals(true, jdbc.queryForObject("SELECT removed FROM board_entries WHERE id = ?", Boolean.class, draft.entryId()));
        assertEquals(BoardEntryConfirmationOutcome.ALREADY_PROCESSED, confirmations.confirm(east, draft.entryId(), draft.revision()));
        verify(sender).sendProtocol(eq(td), argThat(result -> result.entryId().equals(replacement.entryId())), eq(false));
        verify(sender, never()).requestConfirmation(any(), any());
        assertEquals(1, entryRepository.findByTournamentId(tournamentId).size());
    }

    @Test
    public void fixReusesApprovalWorkflowAndInvalidatesOldButtonsWithoutCreatingAnotherEntry() {
        setting(east, SettingKey.REQUEST_RESULT_CONFIRMATION, true);
        setting(west, SettingKey.NOTIFY_OWN_BOARD_RESULTS, true);
        PairBoardResult original = write();
        assertTrue(options.getAvailableOpponents(north, 1).isEmpty(), "Drafts reserve both pairs too");
        assertEquals(BoardEntryConfirmationOutcome.APPROVED, confirmations.confirm(east, original.entryId(), original.revision()));
        BoardEntryEditDto snapshot = edits.getLastEntry(north);
        assertEquals(original.entryId(), snapshot.entry().id());
        clearInvocations(sender);
        PairBoardResult fixed = edits.updateLastEntry(north, original.entryId(), snapshot.entry().revision(), new RawBoardEntry("3NT", "E", "H10", -1));
        assertEquals(original.entryId(), fixed.entryId());
        assertEquals(original.revision() + 1, fixed.revision());
        assertEquals(BoardEntryStatus.DRAFT, fixed.status());
        verify(sender).requestConfirmation(eq(east), argThat(result -> result.revision() == fixed.revision()));
        verify(sender, never()).sendProtocol(any(), any(), anyBoolean());
        assertThrows(BoardEntryStateException.class, () -> confirmations.confirm(east, original.entryId(), original.revision()));
        assertThrows(BoardEntryStateException.class, () -> edits.updateLastEntry(north, original.entryId(), original.revision(), raw));
        assertEquals(BoardEntryConfirmationOutcome.APPROVED, confirmations.confirm(east, fixed.entryId(), fixed.revision()));
        verify(sender).sendProtocol(eq(north), argThat(result -> result.entryId().equals(original.entryId())), eq(false));
        verify(sender).sendFullResult(eq(west), any(), eq(false));
        assertEquals(1, entryRepository.findByTournamentId(tournamentId).size());
    }

    @Test
    public void fixTracksLatestSubmissionAcrossStandaloneAndTournamentInputAndNotApprovals() {
        int board = boards.addBoard(19);
        standaloneBoards.add(board);
        PairBoardResult simple = standalone.addBoardEntryImps(north, board, raw, 0.2);
        standaloneEntries.add(simple.entryId());
        assertEquals(0.2, entryRepository.findLastSubmission(north).orElseThrow().impTrimFraction());
        setting(east, SettingKey.REQUEST_RESULT_CONFIRMATION, true);
        PairBoardResult tournament = write();
        BoardEntryEditDto oldDialog = edits.getLastEntry(north);
        assertTrue(oldDialog.tournamentEntry());
        standalone.addBoardEntryImps(north, board, raw, 0.2);
        confirmations.confirm(east, tournament.entryId(), tournament.revision());
        BoardEntryEditDto latest = edits.getLastEntry(north);
        assertEquals(simple.entryId(), latest.entry().id());
        assertEquals("IMP", latest.countType());
        assertFalse(latest.tournamentEntry());
        assertThrows(BoardEntryStateException.class, () -> edits.updateLastEntry(north,
                oldDialog.entry().id(), oldDialog.entry().revision(), raw));
        PairBoardResult fixed = edits.updateLastEntry(north, latest.entry().id(), latest.entry().revision(), new RawBoardEntry("pass", null, null, 0));
        assertEquals(simple.entryId(), fixed.entryId());
        assertEquals("IMP", fixed.countType());
        assertEquals(0.2, entryRepository.findLastSubmission(north).orElseThrow().impTrimFraction());
    }

    @Test
    public void fixDirectorKeepsItsRoleAndStopsThePreviousWriterFromEditingOverTheDirector() {
        PairBoardResult original = write();
        setting(east, SettingKey.REQUEST_RESULT_CONFIRMATION, true);
        PairBoardResult byDirector = entries.addTournamentBoardEntryByTd(td, 1, raw, north, east);
        assertEquals(original.entryId(), byDirector.entryId());
        assertThrows(BoardEntryStateException.class, () -> edits.getLastEntry(north));
        BoardEntryEditDto latest = edits.getLastEntry(td);
        assertTrue(latest.directorEntry());
        clearInvocations(sender);
        PairBoardResult fixed = edits.updateLastEntry(td, latest.entry().id(), latest.entry().revision(), new RawBoardEntry("pass", null, null, 0));
        assertEquals(byDirector.entryId(), fixed.entryId());
        assertEquals(BoardEntryStatus.APPROVED, fixed.status());
        verify(sender, never()).requestConfirmation(any(), any());
        verify(sender).sendProtocol(eq(td), any(), eq(false));
        assertEquals(1, entryRepository.findByTournamentId(tournamentId).size());
        assertThrows(LastBoardEntryNotFoundException.class, () -> edits.updateLastEntry(south, latest.entry().id(), latest.entry().revision(), raw));
    }

    @Test
    public void fixNeverFallsBackToOlderResultAfterRejectionAndCannotEditFinishedTournament() {
        entries.addTournamentBoardEntryForPlayer(north, 2, raw, east, PairSide.NS);
        setting(east, SettingKey.REQUEST_RESULT_CONFIRMATION, true);
        PairBoardResult draft = write();
        confirmations.reject(east, draft.entryId(), draft.revision());
        assertThrows(LastBoardEntryNotFoundException.class, () -> edits.getLastEntry(north));
        PairBoardResult replacement = write();
        tournaments.setPreliminaryResultsStatus(td);
        tournaments.finishTournament(td);
        assertThrows(TournamentStateException.class, () -> edits.getLastEntry(north));
        assertThrows(TournamentStateException.class, () -> edits.updateLastEntry(north, replacement.entryId(), replacement.revision(), raw));
        assertEquals("DRAFT", status(replacement.entryId()));
    }

    @Test
    public void draftIsCommittedBeforeRequestsAndExcludedFromAllReportsUntilEitherOpponentApproves() throws Exception {
        setting(east, SettingKey.REQUEST_RESULT_CONFIRMATION, true);
        setting(west, SettingKey.REQUEST_RESULT_CONFIRMATION, true);
        setting(south, SettingKey.REQUEST_RESULT_CONFIRMATION, true);
        setting(south, SettingKey.NOTIFY_OWN_BOARD_RESULTS, true);
        setting(east, SettingKey.NOTIFY_OWN_BOARD_RESULTS, true);
        var committedBeforeRequest = new AtomicBoolean();
        doAnswer(call -> {
            PairBoardResult sent = call.getArgument(1);
            try (Connection connection = dataSource.getConnection();
                 PreparedStatement statement = connection.prepareStatement("SELECT status FROM board_entries WHERE id = ?")) {
                statement.setObject(1, sent.entryId());
                try (ResultSet row = statement.executeQuery()) {
                    committedBeforeRequest.set(row.next() && row.getString(1).equals("DRAFT"));
                }
            }
            return null;
        }).when(sender).requestConfirmation(any(), any());
        PairBoardResult draft = write();
        assertEquals(BoardEntryStatus.DRAFT, draft.status());
        assertEquals("DRAFT", status(draft.entryId()));
        assertTrue(draft.protocol().isEmpty());
        assertTrue(committedBeforeRequest.get());
        verify(sender).requestConfirmation(east, draft);
        verify(sender).requestConfirmation(west, draft);
        verify(sender, never()).requestConfirmation(eq(south), any());
        verify(sender, never()).sendProtocol(any(), any(), anyBoolean());
        assertTrue(entryRepository.findByTournamentId(tournamentId).isEmpty());
        assertTrue(entryRepository.findByBoardId(draft.entry().board().id()).isEmpty());
        assertTrue(results.getResults(td).ranks().isEmpty());
        assertTrue(results.getProtocols(td).stream().allMatch(protocol -> protocol.protocol().isEmpty()));
        UUID nodeId = jdbc.queryForObject("SELECT node_id FROM tournament_node_entries WHERE board_entry_id = ?", UUID.class, draft.entryId());
        assertEquals(List.of(1), nodes.getDealsNotPlayed(nodeId));
        assertTrue(nodes.findNextNodeForPlayer(north, tournamentId).isPresent());

        setting(north, SettingKey.SHOW_OWN_PAIR_POINTS, true);
        setting(east, SettingKey.SHOW_OWN_PAIR_POINTS, true);
        clearInvocations(sender);
        assertEquals(BoardEntryConfirmationOutcome.APPROVED, confirmations.confirm(east, draft.entryId(), draft.revision()));
        assertEquals("APPROVED", status(draft.entryId()));
        assertEquals(1, entryRepository.findByTournamentId(tournamentId).size());
        assertEquals(2, results.getResults(td).ranks().size());
        assertEquals(1, results.getProtocols(td).getFirst().protocol().size());
        assertTrue(nodes.getDealsNotPlayed(nodeId).isEmpty());
        assertTrue(nodes.findNextNodeForPlayer(north, tournamentId).isEmpty());
        ArgumentCaptor<PairBoardResult> delivered = ArgumentCaptor.forClass(PairBoardResult.class);
        verify(sender).sendProtocol(eq(north), delivered.capture(), eq(true));
        assertEquals(BoardEntryStatus.APPROVED, delivered.getValue().status());
        assertEquals(1, delivered.getValue().protocol().size());
        verify(sender).sendFullResult(eq(south), any(), eq(false));
        verify(sender).sendFullResult(eq(east), any(), eq(true));
        verify(sender, never()).sendFullResult(eq(west), any(), anyBoolean());
        clearInvocations(sender);
        assertEquals(BoardEntryConfirmationOutcome.ALREADY_PROCESSED, confirmations.confirm(west, draft.entryId(), draft.revision()));
        assertEquals(BoardEntryConfirmationOutcome.ALREADY_PROCESSED, confirmations.reject(east, draft.entryId(), draft.revision()));
        verifyNoInteractions(sender);
    }

    @Test
    public void authorPartnerAndOutsidersCannotApproveAndEditedDraftRejectsOldButtons() {
        setting(east, SettingKey.REQUEST_RESULT_CONFIRMATION, true);
        PairBoardResult first = write();
        for (UUID unauthorized : List.of(north, south, td)) {
            assertThrows(TournamentAccessException.class, () -> confirmations.confirm(unauthorized, first.entryId(), first.revision()));
            assertThrows(TournamentAccessException.class, () -> confirmations.reject(unauthorized, first.entryId(), first.revision()));
        }
        PairBoardResult updated = entries.addTournamentBoardEntryForPlayer(north, 1,
                new RawBoardEntry("3NT", "N", "cK", 0), east, PairSide.NS);
        assertEquals(first.entryId(), updated.entryId());
        assertTrue(updated.revision() > first.revision());
        clearInvocations(sender);
        assertThrows(BoardEntryStateException.class, () -> confirmations.confirm(east, first.entryId(), first.revision()));
        assertThrows(BoardEntryStateException.class, () -> confirmations.reject(east, first.entryId(), first.revision()));
        assertEquals("DRAFT", status(first.entryId()));
        verifyNoInteractions(sender);
        assertEquals(BoardEntryConfirmationOutcome.APPROVED, confirmations.confirm(west, updated.entryId(), updated.revision()));
    }

    @Test
    public void rejectionSoftDeletesResultAndAllowsEnteringTheSameBoardAgainWithANewId() {
        setting(east, SettingKey.REQUEST_RESULT_CONFIRMATION, true);
        PairBoardResult draft = write();
        clearInvocations(sender);
        assertEquals(BoardEntryConfirmationOutcome.REJECTED, confirmations.reject(east, draft.entryId(), draft.revision()));
        assertEquals(true, jdbc.queryForObject("SELECT removed FROM board_entries WHERE id = ?", Boolean.class, draft.entryId()));
        verify(sender).sendRejection(eq(north), argThat(entry -> entry.id().equals(draft.entryId())));
        verify(sender, never()).sendProtocol(any(), any(), anyBoolean());
        PairBoardResult replacement = write();
        assertNotEquals(draft.entryId(), replacement.entryId());
        assertEquals(BoardEntryStatus.DRAFT, replacement.status());
        assertEquals(BoardEntryConfirmationOutcome.ALREADY_PROCESSED, confirmations.confirm(east, draft.entryId(), draft.revision()));
    }

    @Test
    public void noConfirmationMeansImmediateApprovalAndDirectorAndStandaloneWritesBypassRequests() {
        setting(south, SettingKey.NOTIFY_OWN_BOARD_RESULTS, true);
        PairBoardResult immediate = write();
        assertEquals(BoardEntryStatus.APPROVED, immediate.status());
        verify(sender).sendProtocol(eq(north), any(), eq(false));
        verify(sender).sendFullResult(eq(south), any(), eq(false));
        verify(sender, never()).requestConfirmation(any(), any());

        setting(east, SettingKey.REQUEST_RESULT_CONFIRMATION, true);
        setting(west, SettingKey.REQUEST_RESULT_CONFIRMATION, true);
        clearInvocations(sender);
        PairBoardResult byDirector = entries.addTournamentBoardEntryByTd(td, 2, raw, north, east);
        assertEquals(BoardEntryStatus.APPROVED, byDirector.status());
        verify(sender).sendProtocol(eq(td), any(), eq(false));
        verify(sender, never()).requestConfirmation(any(), any());

        int board = boards.addBoard(19);
        standaloneBoards.add(board);
        clearInvocations(sender);
        PairBoardResult simple = standalone.addBoardEntryMp(north, board, raw);
        standaloneEntries.add(simple.entryId());
        assertEquals(BoardEntryStatus.APPROVED, simple.status());
        verify(sender).sendProtocol(eq(north), any(), eq(false));
        verify(sender, never()).requestConfirmation(any(), any());
        assertEquals(simple.entryId(), standalone.addBoardEntryMp(north, board, raw).entryId());
        transactions.executeTransactional(() -> entryRepository.softDelete(simple.entryId()));
        PairBoardResult replacement = standalone.addBoardEntryMp(north, board, raw);
        standaloneEntries.add(replacement.entryId());
        assertNotEquals(simple.entryId(), replacement.entryId());
    }

    @Test
    public void finishedTournamentDoesNotAllowConfirmingOrRejectingPendingEntries() {
        setting(east, SettingKey.REQUEST_RESULT_CONFIRMATION, true);
        PairBoardResult draft = write();
        tournaments.setPreliminaryResultsStatus(td);
        tournaments.finishTournament(td);
        clearInvocations(sender);
        assertThrows(TournamentStateException.class, () -> confirmations.confirm(east, draft.entryId(), draft.revision()));
        assertThrows(TournamentStateException.class, () -> confirmations.reject(east, draft.entryId(), draft.revision()));
        assertEquals("DRAFT", status(draft.entryId()));
        verifyNoInteractions(sender);
    }

    @Test
    public void twoSimultaneousApprovalsChangeStateAndNotifyOnlyOnce() throws Exception {
        setting(east, SettingKey.REQUEST_RESULT_CONFIRMATION, true);
        setting(west, SettingKey.REQUEST_RESULT_CONFIRMATION, true);
        PairBoardResult draft = write();
        clearInvocations(sender);
        var start = new CountDownLatch(1);
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<BoardEntryConfirmationOutcome> first = executor.submit(() -> {
                assertTrue(start.await(10, TimeUnit.SECONDS));
                return confirmations.confirm(east, draft.entryId(), draft.revision());
            });
            Future<BoardEntryConfirmationOutcome> second = executor.submit(() -> {
                assertTrue(start.await(10, TimeUnit.SECONDS));
                return confirmations.confirm(west, draft.entryId(), draft.revision());
            });
            start.countDown();
            assertEquals(Set.of(BoardEntryConfirmationOutcome.APPROVED, BoardEntryConfirmationOutcome.ALREADY_PROCESSED),
                    Set.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS)));
        }
        assertEquals("APPROVED", status(draft.entryId()));
        verify(sender, times(1)).sendProtocol(eq(north), any(), eq(false));
    }

    private PairBoardResult write() {
        return entries.addTournamentBoardEntryForPlayer(north, 1, raw, east, PairSide.NS);
    }

    private void setting(UUID userId, SettingKey key, boolean value) {
        settings.setSetting(userId, key.name(), Boolean.toString(value));
    }

    private String status(UUID entryId) {
        return jdbc.queryForObject("SELECT status FROM board_entries WHERE id = ?", String.class, entryId);
    }

    private UUID user() {
        UUID id = users.register(new UserDto(null, null, "Анна", "Иванова", 5d));
        userIds.add(id);
        return id;
    }

    @AfterEach
    public void removeOnlyThisTestsCommittedFixtures() {
        transactions.executeTransactional(() -> {
            var ids = new HashSet<>(standaloneEntries);
            var boardIds = new HashSet<>(standaloneBoards);
            List<UUID> pairIds = tournamentId == null ? List.of() : tournamentRepository.getAllPairs(tournamentId);
            if (tournamentId != null) {
                ids.addAll(jdbc.query("SELECT tne.board_entry_id FROM tournament_node_entries tne JOIN tournament_nodes tn ON tn.id = tne.node_id WHERE tn.tournament_id = ?",
                        (rs, row) -> rs.getObject(1, UUID.class), tournamentId));
                boardIds.addAll(jdbc.queryForList("SELECT board_id FROM tournament_boards WHERE tournament_id = ?", Integer.class, tournamentId));
                jdbc.update("DELETE FROM tournament_node_entries WHERE node_id IN (SELECT id FROM tournament_nodes WHERE tournament_id = ?)", tournamentId);
                jdbc.update("DELETE FROM tournament_node_boards WHERE node_id IN (SELECT id FROM tournament_nodes WHERE tournament_id = ?)", tournamentId);
                jdbc.update("DELETE FROM tournament_nodes WHERE tournament_id = ?", tournamentId);
                for (String table : List.of("tournament_boards", "tournament_pairs", "tournament_players", "tournament_tds")) {
                    jdbc.update("DELETE FROM " + table + " WHERE tournament_id = ?", tournamentId);
                }
            }
            delete("board_entries", "id", ids);
            delete("users_current", "user_id", userIds);
            if (tournamentId != null) {
                jdbc.update("DELETE FROM tournaments WHERE id = ?", tournamentId);
            }
            delete("pairs", "id", pairIds);
            delete("boards", "id", boardIds);
            delete("user_settings", "user_id", userIds);
            delete("external_accounts", "user_id", userIds);
            delete("users", "id", userIds);
        });
    }

    private void delete(String table, String column, Collection<?> ids) {
        if (!ids.isEmpty()) {
            new NamedParameterJdbcTemplate(jdbc).update("DELETE FROM " + table + " WHERE " + column + " IN (:ids)", Map.of("ids", ids));
        }
    }
}
