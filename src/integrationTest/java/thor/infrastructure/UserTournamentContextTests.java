package thor.infrastructure;

import org.springframework.test.context.bean.override.mockito.MockitoBean;
import thor.bridge_tournament.core.port.output.BoardResultSender;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import thor.bridge_tournament.BridgeTournamentApplication;
import thor.bridge_tournament.core.domain.CurrentTournamentManager;
import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.UserTournamentContextDto;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.core.port.input.UserService;
import thor.bridge_tournament.core.port.output.repository.CurrentTournamentRepository;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ContextConfiguration(classes = BridgeTournamentApplication.class)
@ActiveProfiles("test")
@ComponentScan(basePackages = {"thor.bridge_tournament.core.service", "thor.bridge_tournament.infrastructure"})
class UserTournamentContextTests {
    @MockitoBean
    private BoardResultSender notificationSender;

    @Autowired private UserIdentityService identities;
    @Autowired private UserService users;
    @Autowired private TournamentService tournaments;
    @Autowired private CurrentTournamentManager current;
    @Autowired private CurrentTournamentRepository pointers;
    @Autowired private EntityManager entityManager;
    @Autowired private JdbcTemplate jdbc;
    @MockitoSpyBean private NamedParameterJdbcTemplate namedJdbc;

    @Test
    void bulkReadReturnsOnlyCompletedExistingProfilesWithoutCreatingOrUpdatingThem() {
        var complete = identity();
        UUID id = register(complete);
        var incomplete = identity();
        UUID incompleteId = users.register(new UserDto(null, "incomplete_context", "\t", "Фамилия", 5d));
        var removed = identity();
        UUID removedId = register(removed);
        entityManager.flush();
        jdbc.update("INSERT INTO external_accounts(provider, external_id, user_id) VALUES ('TELEGRAM', ?, ?)",
                incomplete.externalId(), incompleteId);
        jdbc.update("UPDATE users SET removed = true WHERE id = ?", removedId);
        int countBefore = jdbc.queryForObject("SELECT count(*) FROM users", Integer.class);
        var unknown = identity();
        clearInvocations(namedJdbc);

        var contexts = identities.getTournamentContexts(List.of(complete, incomplete, removed, unknown, complete));

        assertEquals(Map.of(complete, new UserTournamentContextDto(id, null, null)), contexts);
        assertEquals(countBefore, jdbc.queryForObject("SELECT count(*) FROM users", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM external_accounts WHERE external_id = ?", Integer.class, unknown.externalId()));
        verify(namedJdbc, times(1)).query(anyString(), any(SqlParameterSource.class),
                org.mockito.ArgumentMatchers.<ResultSetExtractor<Map<ExternalIdentity, UserTournamentContextDto>>>any());
    }

    @Test
    void readsBothCurrentRolesAndFreshStatusesWhileIgnoringStalePointers() {
        var director = identity();
        UUID td = register(director);
        var player = identity();
        UUID actor = register(player);
        var outsider = identity();
        UUID stranger = register(outsider);
        tournaments.createTournament(td, 18, "IMP", "Player role", null, true);
        UUID playedId = current.getByTd(td).getUuid();
        tournaments.addPlayer(td, actor);
        tournaments.createTournament(actor, null, "MP", "Director role", null, false);
        UUID directedId = current.getByTd(actor).getUuid();
        pointers.switchPlayer(playedId, stranger);
        pointers.switchTd(playedId, stranger);
        entityManager.flush();
        jdbc.update("UPDATE tournaments SET status = 'STARTED' WHERE id = ?", playedId);
        jdbc.update("UPDATE tournaments SET status = 'PRELIMINARY_RESULTS' WHERE id = ?", directedId);

        var contexts = identities.getTournamentContexts(List.of(director, player, outsider));
        var actorContext = contexts.get(player);
        assertEquals(actor, actorContext.userId());
        assertEquals(playedId, actorContext.playerTournament().id());
        assertEquals(TournamentStatus.STARTED, actorContext.playerTournament().status());
        assertTrue(actorContext.playerTournament().withMovement());
        assertEquals(directedId, actorContext.directorTournament().id());
        assertEquals(TournamentStatus.PRELIMINARY_RESULTS, actorContext.directorTournament().status());
        assertFalse(actorContext.directorTournament().withMovement());
        assertEquals(playedId, contexts.get(director).directorTournament().id());
        assertEquals(new UserTournamentContextDto(stranger, null, null), contexts.get(outsider));

        jdbc.update("UPDATE tournaments SET status = 'FINISHED' WHERE id IN (?, ?)", playedId, directedId);
        var finished = identities.getTournamentContexts(List.of(player)).get(player);
        assertEquals(TournamentStatus.FINISHED, finished.playerTournament().status());
        assertEquals(TournamentStatus.FINISHED, finished.directorTournament().status());
    }

    @Test
    void pairedPlayersAreRecognizedAndRemovedTournamentsDoNotContributeRoles() {
        var director = identity();
        UUID td = register(director);
        var player = identity();
        UUID actor = register(player);
        UUID partner = register(identity());
        tournaments.createTournament(td, null, "IMP", "Paired player", null, false);
        UUID tournamentId = current.getByTd(td).getUuid();
        tournaments.addPair(td, actor, partner);
        entityManager.flush();

        var context = identities.getTournamentContexts(List.of(player)).get(player);
        assertEquals(tournamentId, context.playerTournament().id());
        assertNull(context.directorTournament());

        jdbc.update("UPDATE tournaments SET removed = true WHERE id = ?", tournamentId);
        var removed = identities.getTournamentContexts(List.of(player, director));
        assertNull(removed.get(player).playerTournament());
        assertNull(removed.get(director).directorTournament());
    }

    @Test
    void readsManyUsersInOneQueryAndDoesNotQueryForAnEmptyBatch() {
        var accounts = IntStream.range(0, 24).mapToObj(index -> identity()).toList();
        accounts.forEach(this::register);
        entityManager.flush();
        clearInvocations(namedJdbc);
        assertTrue(identities.getTournamentContexts(List.of()).isEmpty());
        verifyNoInteractions(namedJdbc);

        assertEquals(accounts.size(), identities.getTournamentContexts(accounts).size());
        verify(namedJdbc, times(1)).query(anyString(), any(SqlParameterSource.class),
                org.mockito.ArgumentMatchers.<ResultSetExtractor<Map<ExternalIdentity, UserTournamentContextDto>>>any());
    }

    private UUID register(ExternalIdentity identity) {
        return identities.register(identity, new UserDto(null, null, "Имя", "Фамилия", 5d));
    }

    private ExternalIdentity identity() {
        return new ExternalIdentity(IdentityProvider.TELEGRAM, UUID.randomUUID().toString());
    }
}
