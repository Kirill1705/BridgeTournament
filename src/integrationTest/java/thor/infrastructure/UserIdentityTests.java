package thor.infrastructure;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.domain.identity.LinkedExternalAccount;
import thor.bridge_tournament.core.domain.player.ProfileField;
import thor.bridge_tournament.core.domain.settings.SettingKey;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.board.RawBoardEntry;
import thor.bridge_tournament.core.port.dto.board.PairBoardResult;
import thor.bridge_tournament.core.port.dto.tournament.CurrentTournamentsDto;
import thor.bridge_tournament.core.exception.AccountLinkException;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.port.input.*;
import thor.bridge_tournament.core.port.output.repository.UserRepository;
import thor.bridge_tournament.core.port.output.repository.TelegramAccountChangeRepository.Change;
import thor.bridge_tournament.core.service.TelegramAccountChangeService;

import java.util.UUID;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;

@InfrastructureTest
public class UserIdentityTests {
    @Autowired private UserIdentityService identities;
    @Autowired private TelegramAccountChangeService accountChanges;
    @Autowired private UserSettingsService settings;
    @Autowired private UserService users;
    @Autowired private TournamentService tournaments;
    @Autowired private UserRepository userRepository;
    @Autowired private BoardService boards;
    @Autowired private BoardEntryService entries;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private EntityManager entityManager;

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void confirmedTransferMergesRegisteredAccountsKeepingTheSourceProfileAndHistory(boolean differentTournaments) {
        long oldTelegramId = 9_800_000_001L;
        long newTelegramId = 9_800_000_002L;
        ExternalIdentity oldAccount = telegram(oldTelegramId);
        ExternalIdentity newAccount = telegram(newTelegramId);
        UUID source = identities.register(oldAccount, new UserDto(null, "old_profile", "Анна", "Иванова", 2d));
        UUID target = registerIdentity(newAccount, "new_profile");
        identities.updateProfile(source, oldAccount, ProfileField.SPORT_CATEGORY, "3.5");
        settings.setSetting(source, SettingKey.ASK_BOARD_LOOKUP_MODE.name(), "true");
        settings.setSetting(target, SettingKey.ASK_BOARD_LOOKUP_MODE.name(), "false");
        tournaments.createTournament(source, "IMP", "Исходный турнир");
        tournaments.createTournament(target, "IMP", "Второй турнир");
        UUID sourceTournament = tournaments.getCurrentTournaments(source).directorTournament().tournament().id();
        UUID targetTournament = tournaments.getCurrentTournaments(target).directorTournament().tournament().id();
        UUID playedTournament = differentTournaments ? targetTournament : sourceTournament;
        UUID partner = users.register(new UserDto(null, null, "Пётр", "Петров", 2d));
        tournaments.joinTournament(playedTournament, target, partner);
        int board = boards.addBoard(1);
        PairBoardResult result = entries.addBoardEntryImps(target, board, new RawBoardEntry("pass", null, null, 0), 0d);
        entityManager.flush();

        Change change = accountChanges.request(source, oldTelegramId, "@New_Profile");
        assertTrue(accountChanges.findContact("new_profile").isEmpty());
        assertEquals(List.of(change.id()), accountChanges.findWaiting("new_profile").stream().map(Change::id).toList());
        accountChanges.rememberContact(newTelegramId, "New_Profile");
        assertEquals(newTelegramId, accountChanges.findContact("new_profile").orElseThrow());
        assertFalse(accountChanges.claimNotification(change, oldTelegramId));
        assertTrue(accountChanges.claimNotification(change, newTelegramId));
        assertFalse(accountChanges.claimNotification(change, newTelegramId));
        accountChanges.decide(change.id(), newTelegramId, "NEW_PROFILE", true);
        entityManager.flush();
        entityManager.clear();

        assertTrue(identities.resolve(oldAccount, "old_profile").isEmpty());
        assertEquals(source, identities.resolve(newAccount, "new_profile").orElseThrow());
        assertEquals(new UserDto(source, "new_profile", "Анна", "Иванова", 3.5), identities.getProfile(source, newAccount));
        assertEquals(true, settings.getSetting(source, SettingKey.ASK_BOARD_LOOKUP_MODE.name()).value());
        CurrentTournamentsDto selected = tournaments.getCurrentTournaments(source);
        if (differentTournaments) assertNull(selected.directorTournament());
        else assertEquals(sourceTournament, selected.directorTournament().tournament().id());
        assertEquals(source, jdbc.queryForObject("SELECT owner_id FROM tournaments WHERE id = ?", UUID.class, targetTournament));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM tournament_tds WHERE tournament_id = ? AND td_id = ?",
                Integer.class, targetTournament, source));
        assertEquals(1, jdbc.queryForObject("""
                SELECT count(*) FROM tournament_pairs tp JOIN pairs p ON p.id = tp.pair_id
                WHERE tp.tournament_id = ? AND ? IN (p.first_player_id, p.second_player_id)
                """, Integer.class, playedTournament, source));
        assertEquals(playedTournament, selected.playerTournament().tournament().id());
        assertEquals(source, jdbc.queryForObject("SELECT writer_id FROM board_entries WHERE id = ?", UUID.class, result.entryId()));
        assertTrue(jdbc.queryForObject("SELECT removed FROM users WHERE id = ?", Boolean.class, target));
        assertThrows(DomainValidationException.class,
                () -> accountChanges.decide(change.id(), newTelegramId, "new_profile", true));
    }

    @Test
    public void transferCannotBeConfirmedFromAnotherAccount() {
        long oldTelegramId = 9_800_000_011L;
        long newTelegramId = 9_800_000_012L;
        ExternalIdentity oldAccount = telegram(oldTelegramId);
        UUID source = registerIdentity(oldAccount, "transfer_source");
        Change change = accountChanges.request(source, oldTelegramId, "@transfer_target");
        assertTrue(accountChanges.claimNotification(change, newTelegramId));

        assertThrows(DomainValidationException.class,
                () -> accountChanges.decide(change.id(), newTelegramId + 1, "transfer_target", true));
        assertEquals(source, identities.resolve(oldAccount, "transfer_source").orElseThrow());
        assertTrue(identities.resolve(telegram(newTelegramId), "transfer_target").isEmpty());
    }

    @Test
    public void transferDoesNotRemoveEitherPairWhenBothProfilesPlayInTheSameTournament() {
        long oldTelegramId = 9_800_000_021L;
        long newTelegramId = 9_800_000_022L;
        ExternalIdentity oldAccount = telegram(oldTelegramId);
        ExternalIdentity newAccount = telegram(newTelegramId);
        UUID source = registerIdentity(oldAccount, "conflict_source");
        UUID target = registerIdentity(newAccount, "conflict_target");
        UUID firstPartner = users.register(new UserDto(null, null, "Анна", "Иванова", null));
        UUID secondPartner = users.register(new UserDto(null, null, "Пётр", "Петров", null));
        tournaments.createTournament(source, "IMP", "Турнир с двумя парами");
        UUID tournament = tournaments.getCurrentTournaments(source).directorTournament().tournament().id();
        tournaments.joinTournament(tournament, source, firstPartner);
        tournaments.joinTournament(tournament, target, secondPartner);
        Change change = accountChanges.request(source, oldTelegramId, "@conflict_target");
        assertTrue(accountChanges.claimNotification(change, newTelegramId));

        assertThrows(DomainValidationException.class,
                () -> accountChanges.decide(change.id(), newTelegramId, "conflict_target", true));
        assertEquals(source, identities.resolve(oldAccount, "conflict_source").orElseThrow());
        assertEquals(target, identities.resolve(newAccount, "conflict_target").orElseThrow());
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM tournament_pairs WHERE tournament_id = ?", Integer.class, tournament));
    }

    @Test
    public void pagedLinkedAccountsReturnTelegramIdsAndUsernamesWithoutPendingLinks() {
        ExternalIdentity first = telegram(9_900_000_001L);
        ExternalIdentity second = telegram(9_900_000_002L);
        identities.register(first, new UserDto(null, "meeting_first", "Анна", "Иванова", null));
        identities.register(second, new UserDto(null, null, "Пётр", "Петров", null));
        UUID pendingUser = users.register(new UserDto(null, null, "Иван", "Иванов", null));
        identities.linkByUsername(pendingUser, IdentityProvider.TELEGRAM, "meeting_pending");

        assertEquals(List.of(new LinkedExternalAccount(first, "meeting_first")),
                identities.listLinkedAccounts(IdentityProvider.TELEGRAM, "9900000000", 1));
        assertEquals(List.of(new LinkedExternalAccount(second, null)),
                identities.listLinkedAccounts(IdentityProvider.TELEGRAM, first.externalId(), 1));
        assertTrue(identities.listLinkedAccounts(IdentityProvider.TELEGRAM, second.externalId(), 10).isEmpty());
    }

    @Test
    public void linkingRegisteringAndRenamingAnAccountPreserveTheProfilesTournamentScope() {
        UUID director = users.register(new UserDto(null, null, "Анна", "Иванова", 2d));
        UUID phoneOwner = users.register(new UserDto(null, null, "Пётр", "Петров", 3d));
        tournaments.createTournament(director, null, "IMP", "Локальный профиль", null, false);
        UUID tournamentId = tournaments.getCurrentTournaments(director).directorTournament().tournament().id();
        UUID userId = tournaments.registerPartnerAndJoin(tournamentId, phoneOwner,
                new UserDto(null, null, "Иван", "Иванов", 2d));
        ExternalIdentity identity = telegram(8_000_000_001L);
        identities.linkByUsername(userId, IdentityProvider.TELEGRAM, "local_partner");
        assertTrue(identities.findLinkedAccount(IdentityProvider.TELEGRAM, "@local_partner").isEmpty());
        assertEquals(userId, identities.resolve(identity, "local_partner").orElseThrow());
        assertEquals(identity, identities.findLinkedAccount(IdentityProvider.TELEGRAM, "@LOCAL_PARTNER").orElseThrow());
        assertEquals(userId, identities.register(identity, new UserDto(null, "local_partner", "Иван", "Иванов", 3d)));
        assertEquals(userId, identities.resolve(identity, "renamed_local_partner").orElseThrow());
        assertTrue(identities.findLinkedAccount(IdentityProvider.TELEGRAM, "local_partner").isEmpty());
        assertEquals(identity, identities.findLinkedAccount(IdentityProvider.TELEGRAM, "renamed_local_partner").orElseThrow());
        entityManager.flush();
        entityManager.clear();
        UserDto saved = userRepository.getById(userId);
        assertFalse(saved.externallyAvailable());
        assertEquals(tournamentId, saved.scopeTournamentId());
        assertTrue(users.findByUsername(IdentityProvider.TELEGRAM, "renamed_local_partner").isEmpty());
        assertEquals(List.of(userId), users.findByUsername(IdentityProvider.TELEGRAM, "renamed_local_partner", tournamentId)
                .stream().map(UserDto::id).toList());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void deferredAccountClaimsPreparedProfileAndPreservesExistingResults(boolean register) {
        UUID userId = users.register(new UserDto(null, null, "Иван", "Иванов", 2d));
        int board = boards.addBoard(1);
        PairBoardResult entry = entries.addBoardEntryImps(userId, board, new RawBoardEntry("pass", null, null, 0), 0d);
        entityManager.flush();
        int usersBefore = jdbc.queryForObject("SELECT count(*) FROM users", Integer.class);
        assertNull(jdbc.queryForObject("SELECT registration_provider FROM users WHERE id = ?", String.class, userId));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM external_accounts WHERE user_id = ?", Integer.class, userId));
        identities.linkByUsername(userId, IdentityProvider.TELEGRAM, " @Prepared_User ");
        identities.linkByUsername(userId, IdentityProvider.TELEGRAM, "prepared_user");
        assertEquals(List.of(userId), users.findByUsername(IdentityProvider.TELEGRAM, "@PREPARED_USER").stream().map(UserDto::id).toList());
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM external_accounts WHERE user_id = ?", Integer.class, userId));
        assertTrue(identities.resolve(telegram(6_000_000_010L), "another_username").isEmpty());

        ExternalIdentity identity = telegram(6_000_000_010L);
        UUID linked = register ? identities.register(identity, new UserDto(null, "PREPARED_USER", "Иван", "Иванов", 2d))
                : identities.resolve(identity, "PREPARED_USER").orElseThrow();

        entityManager.flush();
        entityManager.clear();
        assertEquals(userId, linked);
        assertEquals(userId, identities.resolve(identity, "renamed_after_link").orElseThrow());
        assertEquals(usersBefore, jdbc.queryForObject("SELECT count(*) FROM users", Integer.class));
        assertEquals("TELEGRAM", jdbc.queryForObject("SELECT registration_provider FROM users WHERE id = ?", String.class, userId));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM pending_external_accounts WHERE user_id = ?", Integer.class, userId));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM external_accounts WHERE user_id = ?", Integer.class, userId));
        assertEquals("Иван", userRepository.getById(userId).name());
        assertEquals("Иванов", userRepository.getById(userId).surname());
        assertEquals(entry.entryId(), entries.addBoardEntryImps(linked, board, new RawBoardEntry("pass", null, null, 0), 0d).entryId());
    }

    @Test
    public void deferredLinkRejectsTakenAccountsAndConflictingReservationsWithoutMergingProfiles() {
        UUID linked = registerIdentity(telegram(6_000_000_011L), "existing_link");
        UUID prepared = users.register(new UserDto(null, null, "Иван", "Иванов", 2d));
        UUID another = users.register(new UserDto(null, null, "Пётр", "Петров", 3d));
        identities.linkByUsername(linked, IdentityProvider.TELEGRAM, "@EXISTING_LINK");
        assertThrows(AccountLinkException.class, () -> identities.linkByUsername(prepared, IdentityProvider.TELEGRAM, "existing_link"));
        assertThrows(AccountLinkException.class, () -> identities.linkByUsername(linked, IdentityProvider.TELEGRAM, "other_username"));
        identities.linkByUsername(prepared, IdentityProvider.TELEGRAM, "pending_link");
        assertThrows(AccountLinkException.class, () -> identities.linkByUsername(another, IdentityProvider.TELEGRAM, "@PENDING_LINK"));
        assertThrows(AccountLinkException.class, () -> identities.resolve(telegram(6_000_000_011L), "pending_link"));
        assertEquals(linked, identities.resolve(telegram(6_000_000_011L), "existing_link").orElseThrow());
        identities.linkByUsername(prepared, IdentityProvider.TELEGRAM, "corrected_link");
        assertTrue(users.findByUsername(IdentityProvider.TELEGRAM, "pending_link").isEmpty());
        assertEquals(prepared, users.findByUsername(IdentityProvider.TELEGRAM, "corrected_link").getFirst().id());
        assertEquals("Иван", userRepository.getById(prepared).name());
        assertNull(userRepository.getById(another).username());
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void simultaneousFirstContactsConsumeReservationOnce() throws Exception {
        UUID userId = users.register(new UserDto(null, null, "Иван", "Иванов", 2d));
        ExternalIdentity identity = telegram(6_000_000_012L);
        String username = "pending_" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
        identities.linkByUsername(userId, IdentityProvider.TELEGRAM, username);
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            var start = new CountDownLatch(1);
            Future<UUID> first = executor.submit(() -> {
                assertTrue(start.await(5, TimeUnit.SECONDS));
                return identities.resolve(identity, username).orElseThrow();
            });
            Future<UUID> second = executor.submit(() -> {
                assertTrue(start.await(5, TimeUnit.SECONDS));
                return identities.resolve(identity, username).orElseThrow();
            });
            start.countDown();
            assertEquals(userId, first.get(15, TimeUnit.SECONDS));
            assertEquals(userId, second.get(15, TimeUnit.SECONDS));
            assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM external_accounts WHERE user_id = ?", Integer.class, userId));
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM pending_external_accounts WHERE user_id = ?", Integer.class, userId));
        } finally {
            jdbc.update("DELETE FROM pending_external_accounts WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM external_accounts WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM users WHERE id = ?", userId);
        }
    }

    @Test
    public void resolvingUnknownAccountNeverCreatesProfileOrTransfersUsername() {
        UUID owner = registerIdentity(telegram(6_000_000_001L), "registered_owner");
        entityManager.flush();
        int usersBefore = jdbc.queryForObject("SELECT count(*) FROM users", Integer.class);
        int accountsBefore = jdbc.queryForObject("SELECT count(*) FROM external_accounts", Integer.class);

        assertTrue(identities.resolve(telegram(6_000_000_002L), "registered_owner").isEmpty());
        assertTrue(identities.resolve(telegram(6_000_000_002L), null).isEmpty());

        assertEquals(usersBefore, jdbc.queryForObject("SELECT count(*) FROM users", Integer.class));
        assertEquals(accountsBefore, jdbc.queryForObject("SELECT count(*) FROM external_accounts", Integer.class));
        assertEquals(owner, users.findByUsername(IdentityProvider.TELEGRAM, "registered_owner").getFirst().id());
    }

    @Test
    public void invalidExplicitRegistrationDoesNotCreateProfileOrAccount() {
        ExternalIdentity identity = telegram(6_000_000_004L);
        int usersBefore = jdbc.queryForObject("SELECT count(*) FROM users", Integer.class);
        assertThrows(thor.bridge_tournament.core.exception.DomainValidationException.class,
                () -> identities.register(identity, new UserDto(null, "invalid", "Анна", " ", 5d)));
        assertThrows(thor.bridge_tournament.core.exception.DomainValidationException.class,
                () -> identities.register(identity, new UserDto(null, "invalid", "Анна", "Иванова", 6d)));
        assertTrue(identities.resolve(identity, "invalid").isEmpty());
        assertEquals(usersBefore, jdbc.queryForObject("SELECT count(*) FROM users", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM external_accounts WHERE external_id = ?",
                Integer.class, identity.externalId()));
    }

    @Test
    public void usernameChangePreservesUserProfileAndBoardEntryOwnership() {
        ExternalIdentity identity = telegram(5_000_000_001L);
        UUID id = registerIdentity(identity, "old_name");
        users.register(new UserDto(id, "old_name", "Name", "Surname", 2.5));
        int board = boards.addBoard(1);
        PairBoardResult first = entries.addBoardEntryImps(id, board, new RawBoardEntry("4S", "N", "cK", 0), 0d);

        UUID renamed = identities.resolve(identity, "new_name").orElseThrow();
        assertEquals(id, renamed);
        UserDto profile = userRepository.getById(renamed);
        assertEquals("new_name", profile.username());
        assertEquals("Name", profile.name());
        assertEquals("Surname", profile.surname());
        assertEquals(2.5, profile.sportCategory());
        assertTrue(users.findByUsername(IdentityProvider.TELEGRAM, "old_name").isEmpty());
        assertEquals(id, users.findByUsername(IdentityProvider.TELEGRAM, "@NEW_NAME").getFirst().id());
        PairBoardResult updated = entries.addBoardEntryImps(renamed, board, new RawBoardEntry("4S", "N", "cK", 1), 0d);
        assertEquals(first.entryId(), updated.entryId());
        assertEquals(1, updated.protocol().size());
    }

    @Test
    public void supportsAbsentAndRemovedUsernameWithoutMergingAccounts() {
        ExternalIdentity identity = telegram(5_000_000_002L);
        UUID withoutUsername = registerIdentity(identity, null);
        assertEquals(withoutUsername, identities.resolve(identity, "added_later").orElseThrow());
        assertEquals(withoutUsername, identities.resolve(identity, null).orElseThrow());
        assertNull(userRepository.getById(withoutUsername).username());
        assertNull(jdbc.queryForObject("SELECT username FROM external_accounts WHERE user_id = ?", String.class, withoutUsername));
        assertNotEquals(withoutUsername, registerIdentity(telegram(5_000_000_003L), null));
    }

    @Test
    public void reusedUsernameDoesNotGrantAccessToAnotherAccountOrLegacyProfile() {
        UUID legacy = users.register(new UserDto(null, "shared_name", "Legacy", "Surname", 5.0));
        UUID first = registerIdentity(telegram(5_000_000_004L), "shared_name");
        int board = boards.addBoard(1);
        PairBoardResult firstEntry = entries.addBoardEntryImps(first, board, new RawBoardEntry("pass", null, null, 0), 0d);
        UUID second = registerIdentity(telegram(5_000_000_005L), "shared_name");
        assertNotEquals(legacy, first);
        assertNotEquals(first, second);
        users.register(new UserDto(second, "shared_name", "Second", "Surname", 3.0));
        assertEquals("Legacy", userRepository.getById(legacy).name());
        assertEquals("Name", userRepository.getById(first).name());
        assertNull(userRepository.getById(first).username());
        assertEquals("Second", userRepository.getById(second).name());
        assertEquals(List.of(second), users.findByUsername(IdentityProvider.TELEGRAM, "@SHARED_NAME").stream().map(UserDto::id).toList());
        assertEquals(first, identities.resolve(telegram(5_000_000_004L), null).orElseThrow());
        assertEquals(firstEntry.entryId(), entries.addBoardEntryImps(first, board, new RawBoardEntry("pass", null, null, 0), 0d).entryId());
    }

    @Test
    public void uniqueIndexIsScopedByProviderCaseInsensitiveAndAllowsAbsentUsernames() {
        UUID first = users.register(new UserDto(null, null, "Имя", "Фамилия", 5.0));
        UUID second = users.register(new UserDto(null, null, "Имя", "Фамилия", 5.0));
        entityManager.flush();
        jdbc.update("INSERT INTO external_accounts(provider, external_id, user_id, username) VALUES ('TELEGRAM', 'unique1', ?, '@Thor1705')", first);
        jdbc.update("INSERT INTO external_accounts(provider, external_id, user_id, username) VALUES ('WEB', 'unique2', ?, 'thor1705')", second);
        jdbc.update("INSERT INTO external_accounts(provider, external_id, user_id, username) VALUES ('TELEGRAM', 'no_name1', ?, NULL)", first);
        jdbc.update("INSERT INTO external_accounts(provider, external_id, user_id, username) VALUES ('TELEGRAM', 'no_name2', ?, NULL)", second);
        assertEquals(first, users.findByUsername(IdentityProvider.TELEGRAM, "@tHoR1705").getFirst().id());
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                "INSERT INTO external_accounts(provider, external_id, user_id, username) VALUES ('TELEGRAM', 'unique3', ?, 'THOR1705')", second));
    }

    @Test
    public void surnameSearchIsExactCaseInsensitiveAndIncludesProfilesWithoutExternalAccounts() {
        UUID first = users.register(new UserDto(null, null, "Анна", " Иванова ", 2d));
        UUID second = users.register(new UserDto(null, null, "Вера", "ИВАНОВА", 3d));
        UUID other = users.register(new UserDto(null, null, "Борис", "Иванов", 4d));
        UUID removed = users.register(new UserDto(null, null, "Удалённый", "Иванова", 4d));
        entityManager.flush();
        jdbc.update("UPDATE users SET removed = true WHERE id = ?", removed);
        entityManager.clear();
        List<UserDto> found = users.findBySurname("  иванова  ");
        assertEquals(java.util.Set.of(first, second), found.stream().map(UserDto::id).collect(java.util.stream.Collectors.toSet()));
        assertTrue(found.stream().allMatch(user -> user.username() == null));
        assertTrue(users.findBySurname("Иван").isEmpty());
        assertEquals(other, users.findBySurname("Иванов").getFirst().id());
        assertTrue(users.findBySurname(null).isEmpty());
        assertTrue(users.findBySurname("  ").isEmpty());
    }

    @Test
    public void profilesAlsoEnforceNormalizedUsernameUniquenessWithinRegistrationProvider() {
        UUID first = registerIdentity(telegram(6_000_000_009L), " @Unique_Profile ");
        UUID web = users.register(new UserDto(null, null, "Имя", "Фамилия", 5d));
        UUID another = users.register(new UserDto(null, null, "Имя", "Фамилия", 5d));
        entityManager.flush();
        jdbc.update("UPDATE users SET registration_provider = 'WEB', username = 'unique_profile' WHERE id = ?", web);
        assertNotEquals(first, web);
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                "UPDATE users SET registration_provider = 'TELEGRAM', username = 'UNIQUE_PROFILE' WHERE id = ?", another));
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void concurrentAccountsWithSameUsernameStayDistinctAndOnlyOneOwnsTheAlias() throws Exception {
        ExternalIdentity firstIdentity = telegram(5_000_000_007L);
        ExternalIdentity secondIdentity = telegram(5_000_000_008L);
        String username = "claimed_" + UUID.randomUUID();
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<UUID> first = executor.submit(() -> {
                ready.countDown();
                assertTrue(start.await(10, TimeUnit.SECONDS));
                return registerIdentity(firstIdentity, username);
            });
            Future<UUID> second = executor.submit(() -> {
                ready.countDown();
                assertTrue(start.await(10, TimeUnit.SECONDS));
                return registerIdentity(secondIdentity, username);
            });
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            UUID firstId = first.get(15, TimeUnit.SECONDS);
            UUID secondId = second.get(15, TimeUnit.SECONDS);
            assertNotEquals(firstId, secondId);
            assertEquals(1, users.findByUsername(IdentityProvider.TELEGRAM, username).size());
            assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM users WHERE username = ?", Integer.class, username));
            assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM external_accounts WHERE provider = 'TELEGRAM' AND external_id IN (?, ?)",
                    Integer.class, firstIdentity.externalId(), secondIdentity.externalId()));
        } finally {
            List<UUID> created = jdbc.query("SELECT user_id FROM external_accounts WHERE provider = 'TELEGRAM' AND external_id IN (?, ?)",
                    (rs, row) -> rs.getObject("user_id", UUID.class), firstIdentity.externalId(), secondIdentity.externalId());
            jdbc.update("DELETE FROM external_accounts WHERE provider = 'TELEGRAM' AND external_id IN (?, ?)", firstIdentity.externalId(), secondIdentity.externalId());
            created.forEach(id -> jdbc.update("DELETE FROM users WHERE id = ?", id));
        }
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void concurrentExplicitRegistrationsCreateExactlyOneUserAndAccount() throws Exception {
        ExternalIdentity identity = telegram(5_000_000_006L);
        String username = "concurrent_" + UUID.randomUUID();
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Callable<UUID> task = (java.util.concurrent.Callable<UUID>) () -> {
                ready.countDown();
                if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Login start timed out");
                return registerIdentity(identity, username);
            };
            Future<UUID> first = executor.submit(task);
            Future<UUID> second = executor.submit(task);
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            UUID created = first.get(15, TimeUnit.SECONDS);
            assertEquals(created, second.get(15, TimeUnit.SECONDS));
            assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM users WHERE username = ?", Integer.class, username));
            assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM external_accounts WHERE provider = 'TELEGRAM' AND external_id = ?", Integer.class, identity.externalId()));
        } finally {
            jdbc.update("DELETE FROM external_accounts WHERE provider = 'TELEGRAM' AND external_id = ?", identity.externalId());
            jdbc.update("DELETE FROM users WHERE username = ?", username);
        }
    }

    private UUID registerIdentity(ExternalIdentity identity, String username) {
        return identities.register(identity, new UserDto(null, username, "Name", "Surname", 5d));
    }

    private ExternalIdentity telegram(long id) {
        return new ExternalIdentity(IdentityProvider.TELEGRAM, Long.toString(id));
    }
}
