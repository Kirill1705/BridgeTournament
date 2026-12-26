package thor.bridge_tournament.web;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.telegram.telegrambots.longpolling.starter.TelegramBotInitializer;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.api.objects.chat.Chat;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.BridgeTournamentApplication;
import thor.bridge_tournament.presentation.telegram.TelegramBotMainClass;
import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.exception.TournamentSelectionChangedException;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.input.UserService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ActiveProfiles({"test", "web"})
@SpringBootTest(classes = BridgeTournamentApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"telegrambots.enabled=true", "bot.token=test-token", "bot.username=BridgeTestBot",
                "bridge.double-dummy.disabled=false",
                "bridge.web.limits.registration=100", "bridge.web.limits.telegram=100", "bridge.web.limits.lookup=100", "bridge.web.password-min-length=7",
                "spring.datasource.url=jdbc:tc:postgresql:15-alpine:///web_auth"})
public class WebLoginTests {
    private static final String LOGIN = "/login";
    private static final String LOGOUT = "/logout";
    private static final String LINK = "/link";
    private static final String METHODS = "methods";
    private static final String PASSWORD_KEY = "password";
    private static final String TELEGRAM_KEY = "telegram";
    private static final String TARGET = "target";
    private static final String ADD_PASSWORD = "PASSWORD";
    private static final String LINK_TELEGRAM = "TELEGRAM";
    private static final String TELEGRAM_REGISTER = "/telegram/register";
    private static final String REGISTER = "/register";
    private static final String TELEGRAM = "/telegram";
    private static final String CHECK = "/telegram/check";
    private static final String PROFILE = "profile";
    private static final String PENDING = "pending";
    private static final String STAGE = "stage";
    private static final String DEVICE = "bridge_device";
    private static final String PASSWORD = "1234567";
    private static final String ID = "id";
    private static final String SURNAME = "Иванов";
    private static final String NAME = "Иван";
    private static final String PRIVATE = "private";
    private static final String INDEX = "/api/director/tournaments";
    private static final String DESK = "/api/director/desk";
    private static final String DIRECTOR = "/api/tournaments/current/director";
    private static final String TEMPLATES = DESK + "/templates";
    private static final String CATALOG = "/api/director/templates";
    private static final String POST = "POST";
    private static final String GET = "GET";
    private static final String PUT = "PUT";
    private static final String CHANGED = "changed";
    private static final Map<String, String> DETAILS = Map.of("name", NAME, "surname", SURNAME);

    @MockitoBean private TelegramClient telegram;
    @MockitoBean private TelegramBotInitializer initializer;
    @Autowired private PasswordEncoder passwords;
    @LocalServerPort private int port;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private TransactionTemplate transactions;
    @Autowired private WebAccounts accounts;
    @Autowired private ObjectMapper json;
    @Autowired private TelegramLogin handler;
    @Autowired private TelegramBotMainClass bot;
    @Autowired private UserIdentityService identities;
    @Autowired private UserService users;
    @Autowired private TournamentService tournaments;

    @Test
    public void servesReactDeepLinksAndDeniesBridgeRoutesAndUnprotectedWrites() throws Exception {
        var browser = new Browser();
        for (String page : List.of("/", LOGIN, "/login/telegram", REGISTER, "/account", "/director", "/director/tournament/boards")) {
            HttpResponse<String> response = browser.get(page);
            assertEquals(200, response.statusCode());
            assertTrue(response.body().contains("id=\"root\""));
        }
        assertEquals(403, browser.get("/api/tournaments").statusCode());
        assertEquals(403, browser.get(INDEX).statusCode());
        assertEquals(403, browser.get("/api/admin/users").statusCode());
        assertEquals(403, browser.get("/login/email").statusCode());
        browser.post(REGISTER, credentials(SURNAME, NAME, PASSWORD), 403);
        browser.post(LOGIN, DETAILS, 403);
        browser.session();
        browser.post("/email", Map.of(), 404);
    }

    @Test
    public void recordsFinalSecurityStatusWithoutLoggingUnmappedPathsOrParameters() throws Exception {
        var browser = new Browser();
        Logger logger = (Logger) LoggerFactory.getLogger(WebRequestLog.class);
        var captured = new ListAppender<ILoggingEvent>();
        captured.start();
        logger.addAppender(captured);
        try {
            HttpResponse<String> denied = browser.get(INDEX);
            assertEquals(403, denied.statusCode());
            String operation = denied.headers().firstValue("X-Operation-Id").orElseThrow();
            assertEquals(403, browser.get("/private-path?secret=private-query").statusCode());
            assertEquals(400, browser.get("/invalid;private-param").statusCode());
            List<String> messages = captured.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
            assertTrue(messages.stream().anyMatch(line -> line.contains("web_request_finished operation_id=" + operation)
                    && line.contains("route=UNKNOWN status=403")));
            assertTrue(messages.contains("web_request_unmapped method=GET area=other status=403"));
            assertTrue(messages.contains("web_request_unmapped method=GET area=other status=400"));
            assertFalse(messages.stream().anyMatch(line -> line.contains("private-")));
        } finally {
            logger.detachAppender(captured);
            captured.stop();
        }
    }

    @Test
    public void registrationRequiresBothNamesAndSevenCharactersWithoutComplexityRules() throws Exception {
        var browser = new Browser();
        assertEquals(7, browser.session().path("passwordMinLength").asInt());
        browser.post(REGISTER, DETAILS, 400);
        browser.post(REGISTER, Map.of("name", NAME, "password", PASSWORD), 400);
        browser.post(REGISTER, Map.of("surname", SURNAME, "password", PASSWORD), 400);
        browser.post(REGISTER, credentials("   ", NAME, PASSWORD), 400);
        browser.post(REGISTER, credentials(SURNAME, "Два слова", PASSWORD), 422);
        browser.post(REGISTER, credentials(SURNAME, NAME, "123456"), 400);
        browser.post(REGISTER, credentials(SURNAME, NAME, "12345😀"), 400);
        assertTrue(browser.session().path(PROFILE).isNull());
        browser.post(REGISTER, credentials("  Иванов ", " Иван ", PASSWORD), 200);
        JsonNode profile = browser.session().path(PROFILE);
        assertEquals(NAME, profile.path("name").asString());
        assertEquals(SURNAME, profile.path("surname").asString());
        assertEquals("PASSWORD", profile.path("channel").asString());
        assertFalse(profile.has("password"));
        assertFalse(profile.has("passwordHash"));
        UUID user = UUID.fromString(profile.path(ID).asString());
        String hash = jdbc.queryForObject("SELECT password_hash FROM web_password_accounts WHERE user_id = ?", String.class, user);
        assertNotEquals(PASSWORD, hash);
        assertTrue(passwords.matches(PASSWORD, hash));
    }

    @Test
    public void sessionSurvivesAYearAndExpiresAfterFourHundredIdleDays() throws Exception {
        var browser = new Browser();
        browser.session();
        browser.post(REGISTER, credentials("Белов", NAME, PASSWORD), 200);
        JsonNode profile = browser.session().path(PROFILE);
        HttpCookie device = browser.device();
        assertTrue(device.isHttpOnly());
        assertEquals(400L * 86400, device.getMaxAge(), 5);
        UUID id = UUID.fromString(profile.path(ID).asString());
        byte[] digest = jdbc.queryForObject("SELECT token_hash FROM web_sessions WHERE user_id = ?", byte[].class, id);
        assertArrayEquals(WebSecrets.hash(device.getValue()), digest);
        jdbc.update("""
                UPDATE web_sessions SET created_at = now() - interval '366 days', last_seen_at = now() - interval '366 days'
                WHERE user_id = ?
                """, id);
        assertEquals(profile, browser.session().path(PROFILE));
        assertTrue(jdbc.queryForObject("SELECT last_seen_at > created_at + interval '365 days' FROM web_sessions WHERE user_id = ?",
                Boolean.class, id));
        assertEquals(400L * 86400, browser.device().getMaxAge(), 5);
        jdbc.update("UPDATE web_sessions SET last_seen_at = now() - interval '401 days' WHERE user_id = ?", id);
        assertTrue(browser.session().path(PROFILE).isNull());
        accounts.deleteExpiredSessions();
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM web_sessions WHERE user_id = ?", Integer.class, id));
    }

    @Test
    public void duplicateCannotChangePasswordAndLoginIgnoresNameCaseOnly() throws Exception {
        var first = new Browser();
        first.session();
        String password = " пар оль ";
        first.post(REGISTER, credentials("Петров", NAME, password), 200);
        JsonNode profile = first.session().path(PROFILE);
        var second = new Browser();
        second.session();
        second.post(REGISTER, credentials(" пЕТРОВ ", "иВАН", PASSWORD), 409);
        String error = second.post(LOGIN, credentials("Петров", NAME, PASSWORD), 401);
        assertEquals(error, second.post(LOGIN, credentials("Неттакого", NAME, PASSWORD), 401));
        second.post(LOGIN, credentials("Петров", NAME, password.strip()), 401);
        assertTrue(second.session().path(PROFILE).isNull());
        second.post(LOGIN, credentials("пЕТРОВ", " иван ", password), 200);
        assertEquals(profile, second.session().path(PROFILE));
        first.post(LOGOUT, Map.of(), 200);
        assertTrue(first.session().path(PROFILE).isNull());
        assertEquals(profile, second.session().path(PROFILE));
        first.post(LOGIN, credentials("Петров", NAME, password), 200);
        second.post("/logout?all=true", Map.of(), 200);
        assertTrue(first.session().path(PROFILE).isNull());
        assertTrue(second.session().path(PROFILE).isNull());
        second.post(REGISTER, credentials("Петров", "Пётр", PASSWORD), 200);
    }

    @Test
    public void concurrentRegistrationsCreateOnlyOneProfile() throws Exception {
        var first = new Browser();
        var second = new Browser();
        first.session();
        second.session();
        var start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<Integer> one = pool.submit(() -> {
                start.await();
                return first.request(REGISTER, credentials("Соколов", NAME, PASSWORD)).statusCode();
            });
            Future<Integer> two = pool.submit(() -> {
                start.await();
                return second.request(REGISTER, credentials("соколов", "ИВАН", PASSWORD)).statusCode();
            });
            start.countDown();
            assertEquals(List.of(200, 409), List.of(one.get(15, TimeUnit.SECONDS), two.get(15, TimeUnit.SECONDS))
                    .stream().sorted().toList());
        }
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE lower(surname) = 'соколов'", Integer.class));
    }

    @Test
    public void telegramAndPasswordRegistrationCannotClaimEachOthersNames() throws Exception {
        long existing = 9876546;
        UUID id = identities.register(identity(existing), new UserDto(null, null, "Алла", "Соколова", 3.5));
        var browser = new Browser();
        browser.session();
        browser.post(REGISTER, credentials("СОКОЛОВА", "алла", PASSWORD), 409);
        browser.post(LOGIN, credentials("Соколова", "Алла", PASSWORD), 401);
        assertEquals(id, identities.resolve(identity(existing), null).orElseThrow());
        browser.post(REGISTER, credentials("Сидоров", NAME, PASSWORD), 200);
        browser.post(LOGOUT, Map.of(), 200);
        long newcomer = 9876547;
        browser.post(TELEGRAM_REGISTER, DETAILS, 410);
        decide(browser.telegramButton(newcomer, 0), newcomer);
        browser.post(CHECK, Map.of(), 200);
        browser.post(TELEGRAM_REGISTER, Map.of("surname", "сидоров", "name", NAME), 409);
        assertTrue(browser.session().path(PROFILE).isNull());
        assertTrue(identities.resolve(identity(newcomer), null).isEmpty());
    }

    @Test
    public void addPasswordRequiresTheOriginalTelegramChatAndFreshConfirmation() {
        var requests = new LoginRequests();
        String device = WebSecrets.token();
        long telegramId = 9876556;
        var link = new LoginRequests.Link(UUID.randomUUID(), WebSecrets.hash(device), telegramId, "test-hash");
        LoginRequests.Ticket ticket = requests.begin(null, link);
        UUID requestId = ticket.view().id();
        assertNull(requests.bind(requestId, telegramId + 1));
        assertFalse(requests.decide(requestId, telegramId, null, true));
        assertEquals(LoginRequests.Purpose.ADD_PASSWORD, requests.bind(requestId, telegramId).purpose());
        requests.cancel(ticket.key());
        assertFalse(requests.decide(requestId, telegramId, null, true));
        assertThrows(ResponseStatusException.class, () -> requests.poll(ticket.key(), device));
    }

    @Test
    public void offlineNamesakesDoNotHideTelegramOrReceiveTheOwnersPassword() throws Exception {
        String surname = "Зайцев";
        long telegramId = 9876557;
        var details = new UserDto(null, null, NAME, surname, 2.5);
        var browser = new Browser();
        browser.session();
        users.register(details);
        users.register(details);
        browser.assertMethods(surname, false, false);
        browser.post(REGISTER, credentials(surname, NAME, PASSWORD), 409);

        UUID owner = identities.register(identity(telegramId), details);
        browser.assertMethods(" ЗАЙЦЕВ ", false, true);
        decide(browser.telegramButton(telegramId, 0), telegramId);
        browser.post(CHECK, Map.of(), 200);
        assertEquals(owner.toString(), browser.session().path(PROFILE).path(ID).asString());
        browser.post(LINK, Map.of(TARGET, ADD_PASSWORD, PASSWORD_KEY, PASSWORD), 200);
        decide(browser.prompt(telegramId, 0), telegramId);
        browser.post(CHECK, Map.of(), 200);
        browser.post(LOGOUT, Map.of(), 200);
        browser.assertMethods(surname, true, true);
        browser.post(LOGIN, credentials(surname, NAME, PASSWORD), 200);
        assertEquals(owner.toString(), browser.session().path(PROFILE).path(ID).asString());
        assertEquals(3, jdbc.queryForObject("SELECT count(*) FROM users WHERE surname = ? AND NOT removed", Integer.class, surname));
    }

    @Test
    public void twoProfilesWithAccessAreStillAmbiguousAndCannotShareAPasswordLogin() throws Exception {
        String surname = "Быков";
        long telegramId = 9876558;
        var browser = new Browser();
        browser.session();
        browser.post(REGISTER, credentials(surname, NAME, PASSWORD), 200);
        String passwordOwner = browser.session().path(PROFILE).path(ID).asString();
        browser.post(LOGOUT, Map.of(), 200);
        UUID telegramOwner = identities.register(identity(telegramId), new UserDto(null, null, NAME, surname, 2.5));
        browser.assertMethods(surname, false, false);
        decide(browser.telegramButton(telegramId, 0), telegramId);
        browser.post(CHECK, Map.of(), 200);
        assertEquals(telegramOwner.toString(), browser.session().path(PROFILE).path(ID).asString());
        browser.post(LINK, Map.of(TARGET, ADD_PASSWORD, PASSWORD_KEY, PASSWORD), 200);
        decide(browser.prompt(telegramId, 0), telegramId);
        browser.post(CHECK, Map.of(), 409);
        browser.post(LOGOUT, Map.of(), 200);
        browser.post(LOGIN, credentials(surname, NAME, PASSWORD), 200);
        assertEquals(passwordOwner, browser.session().path(PROFILE).path(ID).asString());
    }

    @Test
    public void telegramOwnerSetsFirstPasswordAfterApprovalAndKeepsSameProfile() throws Exception {
        long telegramId = 9876550;
        UUID user = identities.register(identity(telegramId), new UserDto(null, null, NAME, "Громов", 2.5));
        var browser = new Browser();
        browser.session();
        browser.assertMethods(" ГРОМОВ ", false, true);
        browser.post(LINK, Map.of(TARGET, ADD_PASSWORD, PASSWORD_KEY, PASSWORD), 401);
        decide(browser.telegramButton(telegramId, 0), telegramId);
        browser.post(CHECK, Map.of(), 200);
        browser.post(LINK, Map.of(TARGET, ADD_PASSWORD, PASSWORD_KEY, "123456"), 400);
        browser.post(LINK, Map.of(TARGET, ADD_PASSWORD, PASSWORD_KEY, PASSWORD), 200);
        assertEquals("ADD_PASSWORD", browser.session().path(PENDING).path("purpose").asString());
        String confirmation = browser.prompt(telegramId, 0);
        decide(confirmation, telegramId + 1);
        browser.post(CHECK, Map.of(), 202);
        browser.assertMethods("Громов", false, true);
        decide(confirmation, telegramId);
        browser.post(CHECK, Map.of(), 200);
        browser.post(CHECK, Map.of(), 410);
        browser.post(LINK, Map.of(TARGET, ADD_PASSWORD, PASSWORD_KEY, "other-secret"), 409);
        browser.assertMethods("Громов", true, true);
        browser.post(LOGOUT, Map.of(), 200);
        browser.post(LOGIN, credentials("Громов", NAME, PASSWORD), 200);
        JsonNode profile = browser.session().path(PROFILE);
        assertEquals(user.toString(), profile.path(ID).asString());
        assertEquals(2.5, profile.path("sportCategory").asDouble());
        assertTrue(profile.path(METHODS).path(TELEGRAM_KEY).asBoolean());
    }

    @Test
    public void passwordOwnerLinksTelegramWithoutUsernameAfterPasswordAndBotConfirmation() throws Exception {
        long telegramId = 9876551;
        var browser = new Browser();
        browser.session();
        browser.assertMethods("Волков", false, false);
        browser.post(REGISTER, credentials("Волков", NAME, PASSWORD), 200);
        String userId = browser.session().path(PROFILE).path(ID).asString();
        browser.assertMethods("волков", true, false);
        browser.post(LINK, Map.of(TARGET, LINK_TELEGRAM, PASSWORD_KEY, "wrong-password"), 401);
        assertTrue(browser.session().path(PENDING).isNull());
        browser.post(LINK, Map.of(TARGET, LINK_TELEGRAM, PASSWORD_KEY, PASSWORD), 200);
        String approval = browser.prompt(telegramId, 0);
        assertTrue(identities.resolve(identity(telegramId), null).isEmpty());
        decide(approval, telegramId);
        browser.post(CHECK, Map.of(), 200);
        browser.assertMethods("волков", true, true);
        assertEquals(userId, identities.resolve(identity(telegramId), null).orElseThrow().toString());
        browser.post(LINK, Map.of(TARGET, LINK_TELEGRAM, PASSWORD_KEY, PASSWORD), 409);
        browser.post(LOGOUT, Map.of(), 200);
        decide(browser.telegramButton(telegramId, 0), telegramId);
        browser.post(CHECK, Map.of(), 200);
        assertEquals(userId, browser.session().path(PROFILE).path(ID).asString());
    }

    @Test
    public void linkingDoesNotMergeAnotherTelegramProfileOrReplacePassword() throws Exception {
        long taken = 9876552;
        UUID existing = identities.register(identity(taken), new UserDto(null, null, NAME, "Котов", 1.0));
        var browser = new Browser();
        browser.session();
        browser.post(REGISTER, credentials("Титов", NAME, PASSWORD), 200);
        JsonNode original = browser.session().path(PROFILE);
        browser.post(LINK, Map.of(TARGET, LINK_TELEGRAM, PASSWORD_KEY, PASSWORD), 200);
        decide(browser.prompt(taken, 0), taken);
        browser.post(CHECK, Map.of(), 409);
        assertEquals(existing, identities.resolve(identity(taken), null).orElseThrow());
        assertEquals(original, browser.session().path(PROFILE));
        browser.assertMethods("Котов", false, true);
        browser.assertMethods("Титов", true, false);
    }

    @Test
    public void reservedUsernameCannotBeClaimedByAnotherProfileAndRightfulOwnerCanFinishLinking() throws Exception {
        var owner = new Browser();
        var other = new Browser();
        owner.session();
        other.session();
        owner.post(REGISTER, credentials("Зимин", NAME, PASSWORD), 200);
        UUID userId = UUID.fromString(owner.session().path(PROFILE).path(ID).asString());
        String username = "Bridge_Test_Reserved";
        long telegramId = 9876555;
        identities.linkByUsername(userId, IdentityProvider.TELEGRAM, username);
        other.post(REGISTER, credentials("Летин", NAME, PASSWORD), 200);
        other.post(LINK, Map.of(TARGET, LINK_TELEGRAM, PASSWORD_KEY, PASSWORD), 200);
        decide(other.prompt(telegramId, 0), telegramId, username);
        other.post(CHECK, Map.of(), 409);
        assertTrue(identities.findLinkedAccount(userId, IdentityProvider.TELEGRAM).isEmpty());
        owner.post(LINK, Map.of(TARGET, LINK_TELEGRAM, PASSWORD_KEY, PASSWORD), 200);
        decide(owner.prompt(telegramId, 0), telegramId, username);
        owner.post(CHECK, Map.of(), 200);
        assertEquals(identity(telegramId), identities.findLinkedAccount(userId, IdentityProvider.TELEGRAM).orElseThrow());
        assertEquals(userId, identities.resolve(identity(telegramId), username).orElseThrow());
    }

    @Test
    public void approvalCannotBeUsedFromAnotherDeviceOrAfterRevocation() throws Exception {
        long telegramId = 9876553;
        var first = new Browser();
        var other = new Browser();
        first.session();
        other.session();
        Map<String, String> login = credentials("Крылов", NAME, PASSWORD);
        first.post(REGISTER, login, 200);
        other.post(LOGIN, login, 200);
        first.post(LINK, Map.of(TARGET, LINK_TELEGRAM, PASSWORD_KEY, PASSWORD), 200);
        decide(first.prompt(telegramId, 0), telegramId);
        String firstToken = first.device().getValue();
        first.device().setValue(other.device().getValue());
        first.post(CHECK, Map.of(), 403);
        first.device().setValue(firstToken);
        other.post("/logout?all=true", Map.of(), 200);
        first.post(CHECK, Map.of(), 401);
        assertTrue(identities.resolve(identity(telegramId), null).isEmpty());
    }

    @Test
    public void declinedLinkDoesNotSignOutOrChangeProfile() throws Exception {
        long telegramId = 9876554;
        var browser = new Browser();
        browser.session();
        browser.post(REGISTER, credentials("Андреев", NAME, PASSWORD), 200);
        JsonNode original = browser.session().path(PROFILE);
        browser.post(LINK, Map.of(TARGET, LINK_TELEGRAM, PASSWORD_KEY, PASSWORD), 200);
        decide(browser.prompt(telegramId, 1), telegramId);
        browser.post(CHECK, Map.of(), 403);
        browser.post(CHECK, Map.of(), 410);
        assertEquals(original, browser.session().path(PROFILE));
        assertTrue(identities.resolve(identity(telegramId), null).isEmpty());
    }

    @Test
    public void newTelegramUserCanRegisterWithoutUsernameAndOnlyApproveFromTheirOwnChat() throws Exception {
        var browser = new Browser();
        long telegramId = 9876543;
        String approve = browser.telegramButton(telegramId, 0);
        decide(approve, telegramId + 1);
        browser.post(CHECK, Map.of(), 202);
        decide(approve, telegramId);
        var other = new Browser();
        other.session();
        other.post(CHECK, Map.of(), 410);
        browser.post(CHECK, Map.of(), 200);
        assertEquals("REGISTER", browser.session().path(PENDING).path(STAGE).asString());
        browser.post(TELEGRAM_REGISTER, Map.of("surname", "Морозов", "name", NAME), 200);
        UUID id = UUID.fromString(browser.session().path(PROFILE).path(ID).asString());
        assertEquals(id, identities.resolve(identity(telegramId), null).orElseThrow());
        browser.post(CHECK, Map.of(), 410);
    }

    @Test
    public void telegramReturnsExistingPlayerWithoutDuplicatingOrOverwritingTheirProfile() throws Exception {
        long telegramId = 9876544;
        UUID id = identities.register(identity(telegramId), new UserDto(null, null, "Ольга", "Орлова", 3.5));
        tournaments.createTournament(id, "MP", "Турнир из бота");
        var browser = new Browser();
        decide(browser.telegramButton(telegramId, 0), telegramId);
        browser.post(CHECK, Map.of(), 200);
        JsonNode profile = browser.session().path(PROFILE);
        assertEquals(id.toString(), profile.path(ID).asString());
        assertEquals(3.5, profile.path("sportCategory").asDouble());
        assertEquals("Ольга", profile.path("name").asString());
        JsonNode history = browser.api(GET, INDEX, null, null, 200);
        assertEquals("Турнир из бота", history.get("items").get(0).get("name").asString());
        assertEquals(tournaments.getCurrentTournaments(id).directorTournament().tournament().id().toString(),
                history.get("items").get(0).get(ID).asString());
    }

    @Test
    public void deniedTelegramRequestCannotBeReused() throws Exception {
        var browser = new Browser();
        long telegramId = 9876545;
        decide(browser.telegramButton(telegramId, 1), telegramId);
        browser.post(CHECK, Map.of(), 403);
        browser.post(CHECK, Map.of(), 410);
        assertTrue(browser.session().path(PROFILE).isNull());
    }

    private static Map<String, String> credentials(String surname, String name, String password) {
        return Map.of("surname", surname, "name", name, "password", password);
    }

    private ExternalIdentity identity(long id) {
        return new ExternalIdentity(IdentityProvider.TELEGRAM, Long.toString(id));
    }

    private void decide(String data, long id) throws Exception {
        decide(data, id, null);
    }

    private void decide(String data, long id, String username) throws Exception {
        Update update = callback(data, id, username);
        assertTrue(handler.canHandle(update));
        handler.handle(update, telegram);
    }

    private Update callback(String data, long id, String username) {
        var message = new Message();
        message.setMessageId(17);
        message.setChat(new Chat(id, PRIVATE));
        var callback = new CallbackQuery();
        callback.setId("login");
        var from = new User(id, NAME, false);
        from.setUserName(username);
        callback.setFrom(from);
        callback.setMessage(message);
        callback.setData(data);
        var update = new Update();
        update.setCallbackQuery(callback);
        return update;
    }

    @Test
    public void webCreationSelectsForLinkedOwnerAndDirectorsDecideInTheirOwnChat() throws Exception {
        long ownerTelegram = 9876911;
        long guestTelegram = 9876912;
        var owner = new Browser();
        owner.session();
        owner.post(REGISTER, credentials("Капитанский", NAME, PASSWORD), 200);
        UUID ownerId = UUID.fromString(owner.session().get(PROFILE).get(ID).asString());
        String first = owner.create("Без Telegram");
        assertNull(tournaments.getCurrentTournaments(ownerId).directorTournament());
        identities.linkVerifiedAccount(ownerId, identity(ownerTelegram), null);
        String name = "Кубок судей";
        String target = owner.create(name);
        owner.api(GET, DESK, first, null, 200);
        assertEquals(target, currentDirector(ownerId));

        UUID guest = identities.register(identity(guestTelegram), new UserDto(null, null, NAME, "Приглашённый", 2.5));
        tournaments.createTournament(guest, "MP", "Предыдущий");
        tournaments.addPlayer(guest, guest);
        String previous = currentDirector(guest);
        String directors = DIRECTOR + "/directors";
        assertThrows(TournamentSelectionChangedException.class,
                () -> tournaments.inviteTournamentDirector(ownerId, guest, UUID.fromString(first)));
        assertFalse(tournaments.getTds(ownerId).stream().anyMatch(d -> d.id().equals(guest)));
        clearInvocations(telegram);
        owner.api(POST, directors, target, Map.of("userId", guest, "invite", false), 204);
        verify(telegram, never()).execute(any(SendMessage.class));
        assertEquals(previous, currentDirector(guest));

        owner.api(POST, directors, target, Map.of("userId", guest, "invite", true), 204);
        InlineKeyboardMarkup prompt = invitation(guestTelegram, name);
        String accept = prompt.getKeyboard().getFirst().getFirst().getCallbackData();
        String decline = prompt.getKeyboard().getFirst().getLast().getCallbackData();
        assertEquals(previous, currentDirector(guest));
        bot.consume(callback(accept, ownerTelegram, null));
        bot.consume(callback(decline, guestTelegram, null));
        bot.consume(callback(accept, guestTelegram, null));
        assertEquals(previous, currentDirector(guest));
        assertEquals(previous, tournaments.getCurrentTournaments(guest).playerTournament().tournament().id().toString());
        assertTrue(tournaments.getTds(ownerId).stream().anyMatch(d -> d.id().equals(guest)));

        clearInvocations(telegram);
        tournaments.inviteTournamentDirector(ownerId, guest);
        String replaced = invitation(guestTelegram, name).getKeyboard().getFirst().getFirst().getCallbackData();
        clearInvocations(telegram);
        tournaments.inviteTournamentDirector(ownerId, guest);
        String latest = invitation(guestTelegram, name).getKeyboard().getFirst().getFirst().getCallbackData();
        bot.consume(callback(replaced, guestTelegram, null));
        assertEquals(previous, currentDirector(guest));
        bot.consume(callback(latest, guestTelegram, null));
        assertEquals(target, currentDirector(guest));
        assertNull(tournaments.getCurrentTournaments(guest).playerTournament());
        assertEquals(guest, tournaments.getRegistrationPlayers(UUID.fromString(previous)).playersWithOutPair().getFirst().id());
        tournaments.createTournament(guest, "MP", "Следующий");
        String next = currentDirector(guest);
        bot.consume(callback(latest, guestTelegram, null));
        assertEquals(next, currentDirector(guest));

        clearInvocations(telegram);
        tournaments.inviteTournamentDirector(ownerId, guest);
        String expired = invitation(guestTelegram, name).getKeyboard().getFirst().getFirst().getCallbackData();
        owner.api(POST, DIRECTOR + "/start", target, null, 204);
        owner.api(POST, DIRECTOR + "/publish-results", target, null, 204);
        owner.api(POST, DIRECTOR + "/finish", target, null, 204);
        bot.consume(callback(expired, guestTelegram, null));
        assertEquals(next, currentDirector(guest));
    }

    @Test
    public void missingTelegramOrDeliveryFailureDoesNotUndoDirectorAccess() throws Exception {
        UUID owner = identities.register(identity(9876913), new UserDto(null, null, NAME, "Организатор", 2.5));
        UUID offline = users.register(new UserDto(null, null, NAME, "Местный", 2.5));
        UUID blocked = identities.register(identity(9876914), new UserDto(null, null, NAME, "Недоступный", 2.5));
        tournaments.createTournament(owner, "MP", "Летний");
        clearInvocations(telegram);
        tournaments.inviteTournamentDirector(owner, offline);
        verify(telegram, never()).execute(any(SendMessage.class));
        doThrow(new TelegramApiException("blocked")).when(telegram).execute(any(SendMessage.class));
        tournaments.inviteTournamentDirector(owner, blocked);
        verify(telegram).execute(any(SendMessage.class));
        assertEquals(3, tournaments.getTds(owner).size());
        assertNull(tournaments.getCurrentTournaments(offline).directorTournament());
        assertNull(tournaments.getCurrentTournaments(blocked).directorTournament());
    }

    private String currentDirector(UUID user) {
        return tournaments.getCurrentTournaments(user).directorTournament().tournament().id().toString();
    }

    private InlineKeyboardMarkup invitation(long telegramId, String name) throws Exception {
        ArgumentCaptor<SendMessage> sent = ArgumentCaptor.forClass(SendMessage.class);
        verify(telegram).execute(sent.capture());
        assertEquals(Long.toString(telegramId), sent.getValue().getChatId());
        assertTrue(sent.getValue().getText().contains(name));
        InlineKeyboardMarkup prompt = (InlineKeyboardMarkup) sent.getValue().getReplyMarkup();
        assertEquals(List.of("Принять", "Отклонить"), prompt.getKeyboard().getFirst().stream().map(button -> button.getText()).toList());
        return prompt;
    }

    @Test
    public void directorHistoryIncludesFinishedButNeverForeignTournaments() throws Exception {
        var owner = new Browser();
        owner.session();
        owner.post(REGISTER, credentials("Судейкин", NAME, PASSWORD), 200);
        owner.session();
        String old = owner.create("Зимний кубок");
        owner.api(POST, DIRECTOR + "/start", old, null, 204);
        owner.api(POST, DIRECTOR + "/publish-results", old, null, 204);
        owner.api(POST, DIRECTOR + "/finish", old, null, 204);
        String recent = owner.create("Весна");
        JsonNode index = owner.api(GET, INDEX, null, null, 200);
        assertFalse(index.has("selected"));
        JsonNode items = index.get("items");
        assertEquals(2, items.size());
        assertEquals(recent, items.get(0).get(ID).asString());
        assertEquals("FINISHED", items.get(1).get("status").asString());
        assertEquals("Судейкин", items.get(1).get("directors").get(0).get("surname").asString());
        owner.api(POST, DIRECTOR + "/start", null, null, 400);
        owner.api(GET, DESK, "invalid", null, 400);
        owner.api(GET, "/api/tournaments/" + recent + "/boards", old, null, 403);
        assertEquals(old, owner.api(GET, DESK, old, null, 200).get("tournament").get(ID).asString());
        var guest = new Browser();
        guest.session();
        guest.post(REGISTER, credentials("Петровский", NAME, PASSWORD), 200);
        String guestId = guest.session().get(PROFILE).get(ID).asString();
        assertEquals(0, guest.api(GET, INDEX, null, null, 200).get("items").size());
        guest.api(POST, DIRECTOR + "/start", old, null, 403);
        guest.api(GET, DESK, old, null, 403);
        guest.api(GET, "/api/admin/users", old, null, 403);
        owner.api(POST, DIRECTOR + "/directors", recent, Map.of("userId", guestId), 204);
        assertNull(tournaments.getCurrentTournaments(UUID.fromString(guestId)).directorTournament());
        assertEquals(2, guest.api(GET, DESK, recent, null, 200).get("directors").size());
        guest.api(POST, DESK + "/boards", recent, Map.of("number", 3), 200);
        guest.api(POST, DESK + "/boards", recent, Map.of("number", 3), 409);
        guest.api(GET, "/api/tournaments/current/boards/3/protocol", recent, null, 200);
        assertEquals(3, owner.api(GET, DESK, recent, null, 200).get("boards").get(0).get("number").asInt());
        owner.session = null;
        owner.api(POST, DIRECTOR + "/start", recent, null, 403);
    }

    @Test
    public void directorFindsProfilesByLiteralPrefixWithinTournament() throws Exception {
        var browser = new Browser();
        browser.session();
        browser.post(REGISTER, credentials("Кудряшов", NAME, PASSWORD), 200);
        browser.session();
        String first = browser.create("С локальными профилями");
        String second = browser.create("Другой состав");
        UUID publicId = identities.register(identity(9876818), new UserDto(null, "fox_query", NAME, "Лисицын", 3.0));
        UUID pendingId = users.register(new UserDto(null, null, "Олег", "Лис", 2.0));
        identities.linkByUsername(pendingId, IdentityProvider.TELEGRAM, "foxquery_pending");
        browser.api(POST, DIRECTOR + "/pairs/with-registration", first, Map.of(
                "tournamentId", first, "first", member("Лискин", "Игорь"), "second", member("Полисов", NAME)), 201);
        String search = DESK + "/profiles?prefix=";
        JsonNode matches = browser.api(GET, search + "лИс", first, null, 200).get("items");
        assertEquals(3, matches.size());
        assertEquals(pendingId.toString(), matches.get(0).get(ID).asString());
        assertEquals(2, browser.api(GET, search + "Лис", second, null, 200).get("items").size());
        assertEquals(0, browser.api(GET, search + "%25", first, null, 200).get("items").size());
        assertEquals(0, browser.api(GET, search + "%40", first, null, 200).get("items").size());
        assertEquals(2, browser.api(GET, search + "%40FoX", first, null, 200).get("items").size());
        JsonNode handles = browser.api(GET, search + "%40fox_", first, null, 200).get("items");
        assertEquals(1, handles.size());
        assertEquals(publicId.toString(), handles.get(0).get(ID).asString());
        browser.api(GET, search + "Лис", null, null, 400);
        String foreign = tournaments.createWebTournament(publicId, "MP", "Чужой турнир").toString();
        browser.api(GET, search + "Лис", foreign, null, 403);
    }

    @Test
    public void liveUpdatesFollowCommittedWebAndBotChangesAndCheckAccess() throws Exception {
        var browser = new Browser();
        browser.deniedSocket("", browser.base);
        browser.session();
        browser.post(REGISTER, credentials("Вестовой", NAME, PASSWORD), 200);
        UUID actor = UUID.fromString(browser.session().get(PROFILE).get(ID).asString());
        browser.deniedSocket("", "https://foreign.invalid");
        try (LiveSocket index = browser.watch("")) {
            String first = browser.create("Живой турнир");
            assertEquals(CHANGED, index.next());
            tournaments.createTournament(actor, "IMP", "Из бота");
            assertEquals(CHANGED, index.next());
            UUID botId = tournaments.getCurrentTournaments(actor).directorTournament().tournament().id();
            var guest = new Browser();
            guest.session();
            guest.post(REGISTER, credentials("Зрительский", NAME, PASSWORD), 200);
            UUID guestId = UUID.fromString(guest.session().get(PROFILE).get(ID).asString());
            guest.deniedSocket(first, guest.base);
            try (LiveSocket firstTab = browser.watch(first);
                 LiveSocket botTab = browser.watch(botId.toString());
                 LiveSocket guestIndex = guest.watch("")) {
                transactions.executeWithoutResult(status -> {
                    jdbc.update("UPDATE tournaments SET name = ? WHERE id = ?", "Откат", UUID.fromString(first));
                    status.setRollbackOnly();
                });
                tournaments.addPlayer(actor, actor);
                assertEquals(CHANGED, botTab.next());
                assertNull(firstTab.messages.poll(300, TimeUnit.MILLISECONDS));
                assertNull(guestIndex.messages.poll());
                jdbc.update("UPDATE users SET sport_category = 2.5 WHERE id = ?", actor);
                assertEquals(CHANGED, firstTab.next());
                assertEquals(CHANGED, botTab.next());
                browser.api(POST, DESK + "/boards", first, Map.of("number", 7), 200);
                assertEquals(CHANGED, firstTab.next());
                browser.api(POST, DIRECTOR + "/directors", first, Map.of("userId", guestId), 204);
                assertEquals(CHANGED, guestIndex.next());
                try (LiveSocket granted = guest.watch(first)) {
                    guest.post(LOGOUT, Map.of(), 200);
                    browser.api(POST, DIRECTOR + "/start", first, null, 204);
                    assertEquals("closed:1008", granted.next());
                }
            }
        }
    }

    @Test
    public void webTabsUseTheirOwnTournamentWhileBotKeepsBothRoles() throws Exception {
        var browser = new Browser();
        browser.session();
        browser.post(REGISTER, credentials("Васильевский", NAME, PASSWORD), 200);
        UUID actor = UUID.fromString(browser.session().get(PROFILE).get(ID).asString());
        String first = browser.create("Судейский");
        assertNull(tournaments.getCurrentTournaments(actor).directorTournament());
        tournaments.createTournament(actor, "MP", "Игровой");
        tournaments.addPlayer(actor, actor);
        UUID playingId = tournaments.getCurrentTournaments(actor).directorTournament().tournament().id();
        String second = browser.create("Другой судейский");
        String addBoard = DESK + "/boards";
        browser.api(POST, addBoard, first, Map.of("number", 1), 200);
        browser.api(POST, addBoard, second, Map.of("number", 2), 200);
        browser.api(POST, DIRECTOR + "/players", first, Map.of("userId", actor), 403);
        browser.api(POST, DIRECTOR + "/pairs/with-registration", first, Map.of(
                "tournamentId", first, "first", Map.of("playerId", actor), "second", member("Осипов", NAME)), 201);
        browser.api(POST, DIRECTOR + "/pairs/with-registration", first, Map.of(
                "tournamentId", second, "first", member("Осипов", NAME), "second", member("Лебедев", NAME)), 409);
        assertEquals(1, browser.api(GET, DESK, first, null, 200).get("boards").get(0).get("number").asInt());
        assertEquals(2, browser.api(GET, DESK, second, null, 200).get("boards").get(0).get("number").asInt());
        assertEquals(playingId, tournaments.getCurrentTournaments(actor).playerTournament().tournament().id());
        assertEquals(playingId, tournaments.getCurrentTournaments(actor).directorTournament().tournament().id());
        assertEquals(actor, tournaments.getRegistrationPlayers(playingId).playersWithOutPair().getFirst().id());
        tournaments.createTournament(actor, "MP", "Переключение в боте");
        browser.api(POST, DIRECTOR + "/start", second, null, 204);
        assertEquals("STARTED", browser.api(GET, DESK, second, null, 200).get("tournament").get("status").asString());
        browser.post(LOGOUT, Map.of(), 200);
        browser.api(GET, DESK, first, null, 403);
    }

    @Test
    public void webPairRegistrationSilentlySelectsTheTournamentForLinkedPlayersOnly() throws Exception {
        var browser = new Browser();
        browser.session();
        browser.post(REGISTER, credentials("Клубов", NAME, PASSWORD), 200);
        UUID director = UUID.fromString(browser.session().get(PROFILE).get(ID).asString());
        identities.linkVerifiedAccount(director, identity(9876931), null);
        String target = browser.create("Клубный турнир");
        String other = browser.create("Вторая вкладка");
        UUID first = identities.register(identity(9876932), new UserDto(null, null, NAME, "Сергеев", 3.0));
        UUID second = identities.register(identity(9876933), new UserDto(null, null, NAME, "Сазонов", 3.0));
        tournaments.createTournament(first, "MP", "Предыдущий турнир");
        UUID previous = UUID.fromString(currentDirector(first));
        tournaments.addPair(first, first, second);

        clearInvocations(telegram);
        String registration = DIRECTOR + "/pairs/with-registration";
        browser.api(POST, registration, target, Map.of("tournamentId", other,
                "first", Map.of("playerId", first), "second", Map.of("playerId", second)), 409);
        assertEquals(previous, tournaments.getCurrentTournaments(first).playerTournament().tournament().id());
        browser.api(POST, registration, target, Map.of("tournamentId", target,
                "first", Map.of("playerId", first), "second", Map.of("playerId", second)), 201);
        for (UUID player : List.of(first, second)) {
            assertEquals(target, tournaments.getCurrentTournaments(player).playerTournament().tournament().id().toString());
        }
        assertNull(tournaments.getCurrentTournaments(first).directorTournament());
        assertEquals(1, tournaments.getRegistrationPlayers(previous).pairs().size());
        assertEquals(other, currentDirector(director));

        UUID pairId = tournaments.getRegistrationPlayers(UUID.fromString(target)).pairs().getFirst().id();
        tournaments.restorePlayerBinding(previous, first);
        tournaments.restorePlayerBinding(previous, second);
        browser.api(POST, registration, target, Map.of("tournamentId", target,
                "first", Map.of("playerId", first), "second", Map.of("playerId", director)), 409);
        assertEquals(previous, tournaments.getCurrentTournaments(first).playerTournament().tournament().id());
        JsonNode repeat = browser.api(POST, registration, target, Map.of("tournamentId", target,
                "first", Map.of("playerId", second), "second", Map.of("playerId", first)), 200);
        assertEquals(pairId.toString(), repeat.get("pairId").asString());
        assertTrue(repeat.get("alreadyRegistered").asBoolean());
        assertEquals(2, repeat.get("restoredBindings").asInt());
        for (UUID player : List.of(first, second)) {
            assertEquals(target, tournaments.getCurrentTournaments(player).playerTournament().tournament().id().toString());
        }
        assertEquals(1, tournaments.getRegistrationPlayers(UUID.fromString(target)).pairs().size());
        assertEquals(other, currentDirector(director));

        UUID offline = users.register(new UserDto(null, null, NAME, "Кулагин", 3.0));
        browser.api(POST, DIRECTOR + "/pairs", other, Map.of("firstPlayerId", director, "secondPlayerId", offline), 204);
        assertEquals(other, currentDirector(director));
        assertEquals(other, tournaments.getCurrentTournaments(director).playerTournament().tournament().id().toString());
        assertNull(tournaments.getCurrentTournaments(offline).playerTournament());
        verify(telegram, never()).execute(any(SendMessage.class));
    }

    @Test
    public void webReplacementChangesRosterWithoutReassigningEitherPlayersBotSelection() throws Exception {
        var browser = new Browser();
        browser.session();
        browser.post(REGISTER, credentials("Котовский", NAME, PASSWORD), 200);
        UUID actor = UUID.fromString(browser.session().get(PROFILE).get(ID).asString());
        UUID player = users.register(new UserDto(null, null, NAME, "Барсов", 3.0));
        UUID replacement = users.register(new UserDto(null, null, NAME, "Медведев", 3.0));
        tournaments.createTournament(actor, "MP", "Замена");
        UUID id = tournaments.getCurrentTournaments(actor).directorTournament().tournament().id();
        tournaments.addPlayer(actor, player);
        tournaments.createTournament(replacement, "IMP", "Другой клуб");
        UUID other = tournaments.getCurrentTournaments(replacement).directorTournament().tournament().id();
        browser.api(PUT, DIRECTOR + "/players/" + player + "/replacement", id.toString(),
                Map.of("userId", replacement), 204);
        assertEquals(replacement, tournaments.getRegistrationPlayers(id).playersWithOutPair().getFirst().id());
        assertEquals(id, jdbc.queryForObject("SELECT player FROM users_current WHERE user_id = ?", UUID.class, player));
        assertEquals(other, tournaments.getCurrentTournaments(replacement).directorTournament().tournament().id());
        assertNull(tournaments.getCurrentTournaments(replacement).playerTournament());
    }

    @Test
    public void directorCatalogWithoutTournamentFiltersSharedAndOwnTemplatesOnly() throws Exception {
        var owner = new Browser();
        assertEquals(403, owner.get(CATALOG).statusCode());
        owner.session();
        owner.post(REGISTER, credentials("Круговой", NAME, PASSWORD), 200);
        UUID actor = UUID.fromString(owner.session().get(PROFILE).get(ID).asString());
        UUID common = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO movements (id, type, pairs_count, rounds_count, body)
                VALUES (?, 'howell', 2, 1, '[[1,2,1]]')
                """, common);
        String movement = """
                {"type":"team_round_robin","pairs":4,"rounds":2,"body":[[1,3,1,1,0],[4,2,1,2,0]]}
                """;
        owner.api(POST, CATALOG, null, Map.of("json", movement, "confirmed", false, "authorId", UUID.randomUUID()), 201);
        String filter = "?pairs=4&rounds=2&team=true";
        JsonNode matches = owner.api(GET, CATALOG + filter, null, null, 200);
        assertEquals(1, matches.size());
        assertTrue(matches.get(0).get("personal").asBoolean());
        String saved = matches.get(0).get(ID).asString();
        assertEquals(actor, jdbc.queryForObject("SELECT author_id FROM movements WHERE id = ?", UUID.class, UUID.fromString(saved)));
        assertEquals(2, owner.api(GET, CATALOG + "/" + saved, null, null, 200).get(1).get("roundNumber").asInt());
        assertEquals(200, owner.get(CATALOG + "/" + saved + "/json").statusCode());
        assertEquals(200, owner.get(CATALOG + "/" + common + "/html").statusCode());
        for (String query : List.of("", "?pairs=4", "?rounds=2", "?team=true", "?rounds=2&pairs=4")) {
            assertEquals(saved, owner.api(GET, CATALOG + query, null, null, 200).get(0).get(ID).asString());
        }
        for (String query : List.of("?pairs=2&team=true", "?rounds=1&team=true", "?rounds=2&team=false")) {
            assertTrue(owner.api(GET, CATALOG + query, null, null, 200).isEmpty());
        }
        owner.api(GET, CATALOG + "?pairs=0", null, null, 400);
        assertNull(tournaments.getCurrentTournaments(actor).directorTournament());
        var other = new Browser();
        other.session();
        other.post(REGISTER, credentials("Туров", NAME, PASSWORD), 200);
        other.session();
        assertTrue(other.api(GET, CATALOG + filter, null, null, 200).isEmpty());
        for (String suffix : List.of("", "/html", "/json")) {
            assertEquals(404, other.get(CATALOG + "/" + saved + suffix).statusCode());
        }
        assertEquals(200, other.get(CATALOG + "/" + common).statusCode());
    }

    @Test
    public void openingLeadsUseOnlyTheSelectedTournamentsSavedContractAndCurrentHands() throws Exception {
        var browser = new Browser();
        browser.session();
        browser.post(REGISTER, credentials("Атакующий", NAME, PASSWORD), 200);
        browser.session();
        String id = browser.create("Атаки");
        for (String surname : List.of("Лесной", "Полевой")) {
            browser.api(POST, DIRECTOR + "/pairs/with-registration", id, Map.of(
                    "tournamentId", id, "first", member(surname, "Пётр"), "second", member(surname, "Олег")), 201);
        }
        String pbn = """
                [Board "1"]
                [Deal "N:AQ95.Q852.KQ4.Q4 KT4.J3.T9653.A97 876.AKT97.AJ8.J5 J32.64.72.KT8632"]
                """;
        browser.api(POST, DESK + "/boards", id, Map.of("number", 1, "pbn", pbn), 200);
        browser.api(POST, DIRECTOR + "/start", id, null, 204);
        JsonNode pairs = browser.api(GET, DESK, id, null, 200).get("roster").get("pairs");
        JsonNode saved = browser.api(PUT, DIRECTOR + "/boards/1/entries", id, Map.of(
                "firstPairPlayerId", pairs.get(0).get("firstPlayer").get(ID).asString(),
                "secondPairPlayerId", pairs.get(1).get("firstPlayer").get(ID).asString(),
                "entry", Map.of("contract", "3NT", "declarer", "N", "lead", "s10", "result", 0)), 200);
        JsonNode entry = saved.get("entry");
        String path = DESK + "/boards/1/entries/" + entry.get(ID).asString() + "/opening-leads";
        int revision = entry.get("revision").asInt();
        JsonNode hands = entry.get("board").get("deal").get("hands");
        Map<String, Object> input = Map.of("revision", revision, "hands", hands);
        JsonNode leads = browser.api(POST, path, id, input, 200);
        assertEquals("E", leads.get("leader").asString());
        assertEquals(13, leads.get("results").size());
        assertEquals(1, leads.get("results").get("sT").asInt());
        assertEquals(-2, leads.get("results").get("cA").asInt());
        browser.api(POST, path, id, Map.of("revision", revision + 1, "hands", hands), 409);
        browser.api(POST, path, id, Map.of("revision", revision, "hands", Map.of()), 409);
        String other = browser.create("Другие атаки");
        browser.api(POST, DESK + "/boards", other, Map.of("number", 1, "pbn", pbn), 200);
        browser.api(POST, path, other, input, 404);
        var guest = new Browser();
        guest.session();
        guest.post(REGISTER, credentials("Зритель", NAME, PASSWORD), 200);
        guest.session();
        guest.api(POST, path, id, input, 403);
    }

    @Test
    public void directorDeletesOnlyTheConfirmedProtocolRowAndCannotDeleteAChangedResult() throws Exception {
        var browser = new Browser();
        browser.session();
        browser.post(REGISTER, credentials("Протоколов", NAME, PASSWORD), 200);
        browser.session();
        String id = browser.create("Снятие результата");
        for (String surname : List.of("Соснов", "Елов", "Рябинов", "Берёзов")) {
            browser.api(POST, DIRECTOR + "/pairs/with-registration", id, Map.of(
                    "tournamentId", id, "first", member(surname, "Пётр"), "second", member(surname, "Олег")), 201);
        }
        browser.api(POST, DIRECTOR + "/start", id, null, 204);
        JsonNode pairs = browser.api(GET, DESK, id, null, 200).get("roster").get("pairs");
        String entries = DIRECTOR + "/boards/7/entries";
        String protocol = "/api/tournaments/current/boards/7/protocol";
        String withdraw = DIRECTOR + "/withdrawals";
        for (int i = 0; i < 4; i += 2) {
            browser.api(PUT, entries, id, Map.of(
                    "firstPairPlayerId", pairs.get(i).get("firstPlayer").get(ID),
                    "secondPairPlayerId", pairs.get(i + 1).get("firstPlayer").get(ID),
                    "entry", Map.of("contract", "pass", "result", 0)), 200);
        }
        JsonNode rows = browser.api(GET, protocol, id, null, 200).get("entries");
        JsonNode previous = rows.get(0).get("entry");
        JsonNode other = rows.get(1).get("entry");
        JsonNode player = previous.get("ns").get("firstPlayer").get(ID);
        browser.api(PUT, entries, id, Map.of("firstPairPlayerId", player,
                "secondPairPlayerId", previous.get("ew").get("firstPlayer").get(ID),
                "entry", Map.of("contract", "1NT", "declarer", "N", "lead", "sA", "result", 0)), 200);
        JsonNode conflict = browser.api(POST, withdraw, id, Map.of("playerId", player,
                "boardNumber", previous.get("board").get("number"), "confirmedEntry", previous), 409);
        assertEquals("withdrawal-confirmation-required", conflict.get("code").asString());
        assertEquals(90, conflict.get("entry").get("points").asInt());
        JsonNode report = browser.api(GET, "/api/tournaments/current/results/report?scoring=IMP", id, null, 200);
        JsonNode current = report.get("protocols").get(0).get("entries").valueStream()
                .map(row -> row.get("entry")).filter(entry -> entry.get(ID).equals(previous.get(ID))).findFirst().orElseThrow();
        assertEquals(90, current.get("points").asInt());
        JsonNode result = browser.api(POST, withdraw, id, Map.of("playerId", player,
                "boardNumber", current.get("board").get("number"), "confirmedEntry", current), 200);
        assertTrue(result.get("removedExistingResult").asBoolean());
        JsonNode remaining = browser.api(GET, protocol, id, null, 200).get("entries");
        assertEquals(1, remaining.size());
        assertEquals(other.get(ID), remaining.get(0).get("entry").get(ID));
    }

    @Test
    public void directorAppliesPersonalTemplateOnlyAfterPreviewAndCorrectsFinishedResult() throws Exception {
        var browser = new Browser();
        browser.session();
        browser.post(REGISTER, credentials("Кубковский", NAME, PASSWORD), 200);
        browser.session();
        String id = browser.create("Клубный");
        for (String surname : List.of("Иванов", "Орлов")) {
            browser.api(POST, DIRECTOR + "/pairs/with-registration", id, Map.of(
                    "tournamentId", id, "first", member(surname, "Пётр"), "second", member(surname, "Олег")), 201);
        }
        String jsonFile = """
                {"type":"howell","pairs":2,"rounds":1,"body":[[1,2,1]]}
                """;
        browser.api(POST, TEMPLATES, id, Map.of("json", jsonFile, "confirmed", false), 201);
        String template = browser.api(GET, TEMPLATES, id, null, 200).get(0).get(ID).asString();
        String schedule = DIRECTOR + "/schedule";
        String plan = schedule + "/template";
        JsonNode preview = browser.api(POST, plan, id,
                Map.of("tournamentId", id, "templateId", template, "boardCount", 2), 200);
        assertTrue(browser.api(GET, schedule, id, null, 200).get("boards").isEmpty());
        browser.api(POST, plan, id, Map.of("tournamentId", id, "templateId", template,
                "boardCount", 2, "confirmation", preview), 204);
        JsonNode selected = browser.api(GET, schedule, id, null, 200);
        assertEquals(2, selected.get("boards").size());
        JsonNode pairs = selected.get("pairs");
        String first = pairs.get(0).get("firstPlayer").get(ID).asString();
        String second = pairs.get(1).get("firstPlayer").get(ID).asString();
        browser.api(POST, DIRECTOR + "/start", id, null, 204);
        String board = DIRECTOR + "/boards/1/entries";
        browser.api(PUT, board, id, Map.of("firstPairPlayerId", first, "secondPairPlayerId", second,
                "entry", Map.of("contract", "pass", "result", 0)), 200);

        String swapPath = schedule + "/swap-pairs";
        Map<String, Object> swap = new LinkedHashMap<>();
        swap.put("tournamentId", id);
        swap.put("firstPairId", pairs.get(0).get(ID).asString());
        swap.put("secondPairId", pairs.get(1).get(ID).asString());
        JsonNode change = browser.api(POST, swapPath, id, swap, 200);
        assertEquals(1, change.get("unchanged").asInt());
        assertEquals(1, change.get("after").size());
        assertEquals(2, change.get("after").get(0).get("board").asInt());
        assertEquals(selected.get("boards").get(1).get("placement").get("ew"), change.get("after").get(0).get("ns"));
        swap.put("confirmation", change);
        browser.api(POST, swapPath, id, swap, 204);
        JsonNode updated = browser.api(GET, schedule, id, null, 200).get("boards");
        JsonNode existing = pairs.get(0);
        JsonNode repeat = browser.api(POST, DIRECTOR + "/pairs/with-registration", id, Map.of(
                "tournamentId", id, "first", Map.of("playerId", first),
                "second", Map.of("playerId", existing.get("secondPlayer").get(ID).asString())), 200);
        assertEquals(existing.get(ID), repeat.get("pairId"));
        assertEquals(0, repeat.get("restoredBindings").asInt());
        assertEquals(updated, browser.api(GET, schedule, id, null, 200).get("boards"));
        assertTrue(updated.valueStream().anyMatch(row -> row.get("placement").equals(change.get("after").get(0))));
        assertTrue(updated.valueStream().anyMatch(row -> row.get("placement").equals(selected.get("boards").get(0).get("placement"))
                && "APPROVED".equals(row.get("status").asString())));

        browser.api(POST, DIRECTOR + "/publish-results", id, null, 204);
        browser.api(POST, DIRECTOR + "/finish", id, null, 204);
        JsonNode corrected = browser.api(PUT, board, id, Map.of("firstPairPlayerId", first, "secondPairPlayerId", second,
                "entry", Map.of("contract", "1NT", "declarer", "N", "lead", "sA", "result", 0)), 200);
        assertEquals(90, corrected.get("points").asInt());
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM users_current WHERE td = ? OR player = ?",
                Integer.class, UUID.fromString(id), UUID.fromString(id)));
        assertEquals(2, browser.api(GET, "/api/tournaments/current/results/report?scoring=MP", id, null, 200)
                .get("results").get("ranks").size());
    }

    private static Map<String, Object> member(String surname, String name) {
        return Map.of("profile", Map.of("surname", surname, "name", name, "sportCategory", 4));
    }

    private static final class LiveSocket implements WebSocket.Listener, AutoCloseable {
        private final BlockingQueue<String> messages = new LinkedBlockingQueue<>();
        private WebSocket socket;

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            if (!"ping".contentEquals(data)) messages.add(data.toString());
            webSocket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket webSocket, int code, String reason) {
            messages.add("closed:" + code);
            return null;
        }

        private String next() throws InterruptedException {
            return messages.poll(5, TimeUnit.SECONDS);
        }

        @Override
        public void close() {
            if (!socket.isOutputClosed()) socket.sendClose(WebSocket.NORMAL_CLOSURE, "");
        }
    }

    private final class Browser {
        private final CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
        private final HttpClient client = HttpClient.newBuilder().cookieHandler(cookies).build();
        private final String base = "http://127.0.0.1:" + port;
        private JsonNode session;

        private WebSocket connect(String id, String origin, LiveSocket listener) {
            URI uri = URI.create("ws://127.0.0.1:" + port + DirectorUpdates.PATH + (id.isEmpty() ? "" : "/" + id));
            return client.newWebSocketBuilder().header("Origin", origin).buildAsync(uri, listener).join();
        }

        private LiveSocket watch(String id) throws InterruptedException {
            var listener = new LiveSocket();
            listener.socket = connect(id, base, listener);
            assertEquals("ready", listener.next());
            return listener;
        }

        private void deniedSocket(String id, String origin) {
            CompletionException error = assertThrows(CompletionException.class, () -> connect(id, origin, new LiveSocket()));
            WebSocketHandshakeException handshake = assertInstanceOf(WebSocketHandshakeException.class, error.getCause());
            assertEquals(403, handshake.getResponse().statusCode());
        }

        private String create(String name) throws Exception {
            return api(POST, INDEX, null, Map.of("name", name, "countType", "IMP"), 200).get(ID).asString();
        }

        private JsonNode api(String method, String path, String id, Object body, int expected) throws Exception {
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(base + path));
            if (id != null) request.header(DirectorAccess.HEADER, id);
            if (session != null) request.header(session.get("csrfHeader").asString(), session.get("csrfToken").asString());
            if (body != null) request.header("Content-Type", "application/json");
            request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
            HttpResponse<String> response = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(expected, response.statusCode(), method + " " + path + " " + response.body());
            return response.body().isEmpty() ? null : json.readTree(response.body());
        }

        private String telegramButton(long id, int index) throws Exception {
            session();
            post(TELEGRAM, Map.of(), 200);
            return prompt(id, index);
        }

        private void assertMethods(String surname, boolean password, boolean telegram) throws Exception {
            JsonNode result = json.readTree(post("/" + METHODS, Map.of("name", NAME, "surname", surname), 200));
            assertEquals(2, result.size());
            assertEquals(password, result.get(PASSWORD_KEY).asBoolean());
            assertEquals(telegram, result.get(TELEGRAM_KEY).asBoolean());
        }

        private String prompt(long id, int index) throws Exception {
            clearInvocations(telegram);
            JsonNode pending = session();
            String link = pending.path("telegramLink").asString();
            assertTrue(link.startsWith("https://t.me/BridgeTestBot?start=web_"));
            var message = new Message();
            message.setChat(new Chat(id, PRIVATE));
            message.setFrom(new User(id, NAME, false));
            message.setText("/start " + link.split("=", 2)[1]);
            var update = new Update();
            update.setMessage(message);
            assertTrue(handler.canHandle(update));
            handler.handle(update, telegram);
            ArgumentCaptor<SendMessage> sent = ArgumentCaptor.forClass(SendMessage.class);
            verify(telegram).execute(sent.capture());
            assertTrue(sent.getValue().getText().contains(pending.path(PENDING).path("comparison").asString()));
            InlineKeyboardMarkup buttons = (InlineKeyboardMarkup) sent.getValue().getReplyMarkup();
            return buttons.getKeyboard().getFirst().get(index).getCallbackData();
        }

        private HttpCookie device() {
            return cookies.getCookieStore().getCookies().stream().filter(c -> DEVICE.equals(c.getName())).findFirst().orElseThrow();
        }

        private JsonNode session() throws Exception {
            HttpResponse<String> response = get(WebConfig.AUTH + "/session");
            assertEquals(200, response.statusCode());
            session = json.readTree(response.body());
            return session;
        }

        private HttpResponse<String> get(String path) throws Exception {
            return client.send(HttpRequest.newBuilder(URI.create(base + path)).GET().build(), HttpResponse.BodyHandlers.ofString());
        }

        private String post(String path, Map<String, String> data, int status) throws Exception {
            HttpResponse<String> response = request(path, data);
            assertEquals(status, response.statusCode(), path + " " + response.body());
            return response.body();
        }

        private HttpResponse<String> request(String path, Map<String, String> data) throws Exception {
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(base + WebConfig.AUTH + path))
                    .header("Content-Type", "application/json");
            if (session != null) request.header(session.path("csrfHeader").asString(), session.path("csrfToken").asString());
            return client.send(request.POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(data)))
                    .build(), HttpResponse.BodyHandlers.ofString());
        }
    }
}
