package thor.infrastructure;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import thor.bridge_tournament.core.domain.CurrentTournamentManager;
import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.domain.settings.TournamentSettings;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.exception.TournamentAccessException;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.UserTournamentContextDto;
import thor.bridge_tournament.core.port.dto.tournament.CurrentTournamentsDto;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.input.TournamentSettingsService;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.core.port.input.UserService;
import thor.bridge_tournament.core.port.output.repository.CurrentTournamentRepository;

import javax.sql.DataSource;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@InfrastructureTest
public class UserTournamentContextTests {
    @Autowired private UserIdentityService identities;
    @Autowired private UserService users;
    @Autowired private TournamentService tournaments;
    @Autowired private TournamentSettingsService settings;
    @Autowired private CurrentTournamentManager current;
    @Autowired private CurrentTournamentRepository pointers;
    @Autowired private EntityManager entityManager;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private DataSource dataSource;
    @MockitoSpyBean private NamedParameterJdbcTemplate namedJdbc;

    @Test
    public void bulkReadReturnsOnlyCompletedExistingProfilesWithoutCreatingOrUpdatingThem() {
        ExternalIdentity complete = identity();
        UUID id = register(complete);
        ExternalIdentity incomplete = identity();
        UUID incompleteId = users.register(new UserDto(null, "incomplete_context", "Имя", "Фамилия", 5d));
        ExternalIdentity removed = identity();
        UUID removedId = register(removed);
        entityManager.flush();
        // Simulate a profile written before the single-word-name constraint existed.
        jdbc.execute("ALTER TABLE users DROP CONSTRAINT ck_users_name_single_word");
        jdbc.update("UPDATE users SET name = E'\\t' WHERE id = ?", incompleteId);
        jdbc.update("INSERT INTO external_accounts(provider, external_id, user_id) VALUES ('TELEGRAM', ?, ?)",
                incomplete.externalId(), incompleteId);
        jdbc.update("UPDATE users SET removed = true WHERE id = ?", removedId);
        int countBefore = jdbc.queryForObject("SELECT count(*) FROM users", Integer.class);
        ExternalIdentity unknown = identity();
        clearInvocations(namedJdbc);

        Map<ExternalIdentity, UserTournamentContextDto> contexts = identities.getTournamentContexts(List.of(complete, incomplete, removed, unknown, complete));

        assertEquals(Map.of(complete, new UserTournamentContextDto(id, null, null)), contexts);
        assertEquals(countBefore, jdbc.queryForObject("SELECT count(*) FROM users", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM external_accounts WHERE external_id = ?", Integer.class, unknown.externalId()));
        verify(namedJdbc, times(1)).query(anyString(), any(SqlParameterSource.class),
                org.mockito.ArgumentMatchers.<ResultSetExtractor<Map<ExternalIdentity, UserTournamentContextDto>>>any());
    }

    @Test
    public void readsBothCurrentRolesAndFreshStatusesWhileIgnoringStalePointers() {
        ExternalIdentity director = identity();
        UUID td = register(director);
        ExternalIdentity player = identity();
        UUID actor = register(player);
        ExternalIdentity outsider = identity();
        UUID stranger = register(outsider);
        tournaments.createTournament(td, 18, "IMP", "Player role", null, true);
        UUID playedId = current.getByTd(td).getUuid();
        tournaments.addPlayer(td, actor);
        tournaments.addTournamentDirector(td, actor);
        pointers.switchPlayer(playedId, stranger);
        pointers.switchTd(playedId, stranger);
        entityManager.flush();
        jdbc.update("UPDATE tournaments SET status = 'STARTED' WHERE id = ?", playedId);

        Map<ExternalIdentity, UserTournamentContextDto> contexts = identities.getTournamentContexts(List.of(director, player, outsider));
        UserTournamentContextDto actorContext = contexts.get(player);
        assertEquals(actor, actorContext.userId());
        assertEquals(playedId, actorContext.playerTournament().id());
        assertEquals(TournamentStatus.STARTED, actorContext.playerTournament().status());
        assertFalse(actorContext.playerTournament().hasSchedule());
        assertEquals(playedId, actorContext.directorTournament().id());
        assertEquals(TournamentStatus.STARTED, actorContext.directorTournament().status());
        assertFalse(actorContext.directorTournament().hasSchedule());
        assertEquals(playedId, contexts.get(director).directorTournament().id());
        assertEquals(new UserTournamentContextDto(stranger, null, null), contexts.get(outsider));
        CurrentTournamentsDto currentTours = tournaments.getCurrentTournaments(actor);
        assertEquals(playedId, currentTours.playerTournament().tournament().id());
        assertEquals(playedId, currentTours.directorTournament().tournament().id());
        assertEquals(List.of(actor), currentTours.playerTournament().players().playersWithOutPair().stream().map(UserDto::id).toList());
        assertNull(tournaments.getCurrentTournaments(stranger).playerTournament());
        assertNull(tournaments.getCurrentTournaments(stranger).directorTournament());

        jdbc.update("UPDATE tournaments SET status = 'FINISHED' WHERE id = ?", playedId);
        UserTournamentContextDto finished = identities.getTournamentContexts(List.of(player)).get(player);
        assertEquals(TournamentStatus.FINISHED, finished.playerTournament().status());
        assertEquals(TournamentStatus.FINISHED, finished.directorTournament().status());
    }

    @Test
    public void migrationKeepsThePlayerBindingWhenLegacyRolesPointToDifferentTournaments() {
        UUID actor = register(identity());
        UUID director = register(identity());
        tournaments.createTournament(actor, "IMP", "Directed");
        tournaments.createTournament(director, "IMP", "Played");
        UUID directed = current.getByTd(actor).getUuid();
        UUID played = current.getByTd(director).getUuid();
        tournaments.addPlayer(director, director);
        entityManager.flush();
        jdbc.execute("ALTER TABLE users_current DROP CONSTRAINT ck_users_current_single_tournament");
        jdbc.update("UPDATE users_current SET player = ? WHERE user_id = ?", played, actor);

        new ResourceDatabasePopulator(new ClassPathResource("db/changelog/changeset/028-single-current-tournament.sql"))
                .execute(dataSource);
        entityManager.clear();

        assertEquals(played, pointers.getTournamentIdByPlayer(actor).orElseThrow());
        assertTrue(pointers.getTournamentIdByTd(actor).isEmpty());
        assertEquals(played, pointers.getTournamentIdByPlayer(director).orElseThrow());
        assertEquals(played, pointers.getTournamentIdByTd(director).orElseThrow());
        assertThrows(DataIntegrityViolationException.class,
                () -> jdbc.update("UPDATE users_current SET td = ? WHERE user_id = ?", directed, actor));
    }

    @Test
    public void pairedPlayersAreRecognizedAndRemovedTournamentsDoNotContributeRoles() {
        ExternalIdentity director = identity();
        UUID td = register(director);
        ExternalIdentity player = identity();
        UUID actor = register(player);
        UUID partner = register(identity());
        tournaments.createTournament(td, null, "IMP", "Paired player", null, false);
        UUID tournamentId = current.getByTd(td).getUuid();
        tournaments.addPair(td, actor, partner);
        settings.editSettings(td).setSetting(TournamentSettings.TEAMS_ENABLED.key().name(), "true");
        entityManager.flush();

        UserTournamentContextDto context = identities.getTournamentContexts(List.of(player)).get(player);
        assertEquals(tournamentId, context.playerTournament().id());
        assertTrue(context.playerTournament().hasPair());
        assertTrue(context.playerTournament().supportsTeams());
        assertNull(context.directorTournament());

        tournaments.addTournamentDirector(td, actor);
        CurrentTournamentsDto bothRoles = tournaments.getCurrentTournaments(actor);
        assertSame(bothRoles.playerTournament(), bothRoles.directorTournament());
        assertEquals(1, bothRoles.playerTournament().players().pairs().size());

        assertFalse(tournaments.detachPlayer(actor, UUID.randomUUID()));
        assertTrue(tournaments.detachPlayer(actor, tournamentId));
        assertFalse(tournaments.detachPlayer(actor, tournamentId));
        assertNull(tournaments.getCurrentTournaments(actor).playerTournament());
        assertEquals(tournamentId, current.getByTd(actor).getUuid());
        assertEquals(tournamentId, current.getByPlayerId(partner).getUuid());
        assertEquals(1, tournaments.getAllPlayers(td).pairs().size());
        assertTrue(tournaments.restorePlayerBinding(tournamentId, actor));
        assertFalse(tournaments.restorePlayerBinding(tournamentId, actor));
        assertEquals(bothRoles.playerTournament().players().pairs(), tournaments.getCurrentTournaments(actor).playerTournament().players().pairs());

        assertFalse(tournaments.detachDirector(actor, UUID.randomUUID()));
        assertTrue(tournaments.detachDirector(actor, tournamentId));
        assertEquals(tournamentId, current.getByPlayerId(actor).getUuid());
        assertNull(tournaments.getCurrentTournaments(actor).directorTournament());
        assertTrue(tournaments.getTds(td).stream().anyMatch(user -> actor.equals(user.id())));
        tournaments.addTournamentDirector(td, actor);
        assertEquals(tournamentId, current.getByTd(actor).getUuid());

        jdbc.update("UPDATE tournaments SET removed = true WHERE id = ?", tournamentId);
        entityManager.clear();
        Map<ExternalIdentity, UserTournamentContextDto> removed = identities.getTournamentContexts(List.of(player, director));
        assertNull(removed.get(player).playerTournament());
        assertNull(removed.get(director).directorTournament());
        assertNull(tournaments.getCurrentTournaments(actor).playerTournament());
        assertNull(tournaments.getCurrentTournaments(actor).directorTournament());
    }

    @ParameterizedTest
    @EnumSource(value = TournamentStatus.class, names = {"CREATED", "STARTED", "PRELIMINARY_RESULTS"})
    public void staleDirectorPointerCannotAdvanceTournamentStatus(TournamentStatus status) {
        UUID owner = register(identity());
        UUID stranger = register(identity());
        tournaments.createTournament(owner, null, "MP", "Director permissions", null, false);
        UUID tournamentId = current.getByTd(owner).getUuid();
        pointers.switchTd(tournamentId, stranger);
        entityManager.flush();
        jdbc.update("UPDATE tournaments SET status = ? WHERE id = ?", status.name(), tournamentId);
        entityManager.clear();
        Runnable transition = switch (status) {
            case CREATED -> () -> tournaments.startTournament(stranger);
            case STARTED -> () -> tournaments.setPreliminaryResultsStatus(stranger);
            case PRELIMINARY_RESULTS -> () -> tournaments.finishTournament(stranger);
            default -> throw new IllegalArgumentException("No next status");
        };
        assertThrows(TournamentAccessException.class, transition::run);
        assertEquals(status.name(), jdbc.queryForObject("SELECT status FROM tournaments WHERE id = ?", String.class, tournamentId));
    }

    @Test
    public void readsManyUsersInOneQueryAndDoesNotQueryForAnEmptyBatch() {
        List<ExternalIdentity> accounts = IntStream.range(0, 24).mapToObj(index -> identity()).toList();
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
